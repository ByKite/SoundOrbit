package com.bykite.soundorbit

import android.Manifest
import android.content.*
import android.content.pm.PackageManager
import android.os.SystemClock
import android.provider.MediaStore
import android.util.Log
import androidx.compose.runtime.*
import com.bykite.soundorbit.audio.*
import com.bykite.soundorbit.music.Music
import kotlinx.coroutines.*
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.*

private const val TAG = "SoundOrbit"
val styles = listOf("原声", "星潮", "夜航")
val names = listOf("木击","掌声","杯鸣")
enum class Page { PLAY, MIX, RECORD, TAP, INFO }

class Studio(private val app: OrbitApplication) {
    val audio = OrbitAudio { error ->
        previewJob?.cancel()
        previewing = false
        finishPerformance()
        playing = false
        message = error
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val vault = Vault(File(app.noBackupFilesDir,"songs"))
    private val sampler = Sampler()
    private val history = ArrayDeque<Project>()
    private lateinit var originals: List<FloatArray>
    @OptIn(ExperimentalCoroutinesApi::class)
    private val renderer = Dispatchers.Default.limitedParallelism(1)
    private var renderJob: Job? = null
    private var recordingJob: Job? = null
    private var previewJob: Job? = null
    private var takeIndex = 0
    private val redoStack = ArrayDeque<Project>()
    private var reel: Performance? = null
    private var printHead = 0L
    var canRedo by mutableStateOf(false)
        private set
    var printing by mutableStateOf(false)
        private set
    var closing by mutableStateOf(false)
        private set
    var takeSeconds by mutableIntStateOf(0)
        private set
    var hasTake by mutableStateOf(false)
        private set
    var triple by mutableStateOf(false)
        private set
    var micStart by mutableLongStateOf(0L)
        private set
    var songs by mutableStateOf<List<Score?>>(List(4) { null })
        private set
    private val taps = mutableListOf<Long>()
    private val tempoTaps = mutableListOf<Long>()
    var tempoCount by mutableIntStateOf(0)
        private set
    private var tapTimer: Job? = null
    private var backgrounded = false
    private var resumeAfterRecord = false
    var score by mutableStateOf(Score())
        private set
    var loop by mutableStateOf<Loop?>(null)
        private set
    var samples by mutableStateOf<List<FloatArray>>(emptyList())
        private set
    var recorded by mutableStateOf(List(3){false})
        private set
    var focusMode by mutableStateOf(false)
        private set
    var playing by mutableStateOf(false)
        private set
    var selected by mutableIntStateOf(0)
        private set
    var page by mutableStateOf(Page.PLAY)
        private set
    var message by mutableStateOf("正在准备三种原创音色")
        private set
    var canUndo by mutableStateOf(false)
        private set
    var recording by mutableStateOf(false)
        private set
    var ioBusy by mutableStateOf(false)
        private set
    var previewing by mutableStateOf(false)
        private set
    var spatial by mutableStateOf(true)
        private set
    var saved by mutableStateOf(List(4){ false })
        private set
    var pending by mutableIntStateOf(-1)
        private set
    var tapCount by mutableIntStateOf(0)
        private set
    val ready get() = samples.size == 3 && !recording && !ioBusy

    fun init() {
        scope.launch {
            try {
                originals = withContext(Dispatchers.Default) { List(3) { Music.preset(it) } }
                saved = withContext(Dispatchers.IO) { List(4) { vault.exists(it) } }
                songs = withContext(Dispatchers.IO) {
                    List(4) { i -> if (saved[i]) runCatching { vault.load(i).score }.getOrNull() else null }
                }
                samples = originals
                message = "点播放，或把金色星拖到青色星"
                render()
            } catch (e: Exception) { failure("音色准备失败", e) }
        }
    }

    private fun failure(msg: String, e: Exception) {
        if (e is CancellationException) throw e
        message = msg
        Log.e(TAG, msg + " / " + e.javaClass.simpleName)
    }

    private fun project() = Project(score,samples,recorded)

    private fun render() {
        val p = project()
        val last = loop
        renderJob?.cancel()
        renderJob = scope.launch {
            try {
                val start = SystemClock.elapsedRealtime()
                val value = last?.reroute(p.score,p.samples) ?: withContext(renderer) {
                    delay(18)
                    Music.remix(p.score,p.samples,last)
                }
                loop = value
                if (playing && !previewing && !backgrounded && !recording) audio.play(value)
                Log.i(TAG,"Rendered style=${p.score.style} bpm=${p.score.bpm} pair=${p.score.call}>${p.score.reply} bend=${p.score.hits.indices.map { p.score.contour(it) }} frames=${value.score.frames} ms=${SystemClock.elapsedRealtime()-start}")
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                stop()
                failure("渲染失败，可撤销再试",e)
            }
        }
    }

    private fun change(next: Project, text: String, start: Boolean = false, remember: Boolean = true) {
        if (!ready || !next.score.valid()) return
        stopPreview()
        if (remember && next != project()) {
            redoStack.clear()
            if (history.size >= 16) history.removeFirst()
            history.addLast(project())
        }
        canUndo = history.isNotEmpty()
        canRedo = redoStack.isNotEmpty()
        score = next.score
        samples = next.samples
        recorded = next.recorded
        pending = -1
        message = text
        if (start && !backgrounded) playing = true
        render()
    }

    fun edit(next: Score, text: String) = change(project().copy(score = next),text)

    fun undo() {
        if (!ready || history.isEmpty()) return
        redoStack.addLast(project())
        change(history.removeLast(),"已撤销上一步",remember=false)
    }

    fun redo() {
        if (!ready || redoStack.isEmpty()) return
        history.addLast(project())
        change(redoStack.removeLast(),"已重做",remember=false)
    }

    fun style(index: Int) {
        if (!ready || index !in styles.indices) return
        val text = listOf("保留原始音色与节奏", "低音与和弦托住问答", "留白更多，听回声展开")[index]
        change(project().copy(score = score.copy(style = index)), text, start = true)
    }

    fun focus() {
        if (!ready || printing || closing || hasTake) return
        focusMode = !focusMode
        open(Page.PLAY)
        if (focusMode && !playing) toggle()
    }

    fun beginPerformance() {
        if (!ready || !playing || !focusMode || printing || hasTake || closing || previewing) return
        val take = audio.startPerformance() ?: return
        reel = take
        printing = true
        takeSeconds = 0
        scope.launch {
            try {
                while (printing) {
                    val head = audio.head
                    withContext(Dispatchers.Default) { take.advance(head) }
                    takeSeconds = take.frames / 48000
                    if (take.full) finishPerformance()
                    if (printing) delay(33)
                }
                val end = printHead
                withContext(Dispatchers.Default) { take.advance(end, finish = true) }
                hasTake = take.frames > 0
                takeSeconds = (take.frames + 47999) / 48000
                if (!hasTake) reel = null
                Log.i(TAG,"Performance frames=${take.frames}")
            } catch (e: Exception) {
                reel = null
                failure("演出录制未完成",e)
            } finally {
                audio.endPerformance()
                closing = false
                printing = false
            }
        }
    }

    fun finishPerformance() {
        if (!printing) return
        printHead = audio.head
        audio.endPerformance()
        printing = false
        closing = true
    }

    fun discardTake() {
        if (!hasTake || ioBusy) return
        reel = null
        takeSeconds = 0
        hasTake = false
        message = "已丢弃这段演出"
    }

    private fun select(i: Int) {
        if (!ready || i !in 0..2) return
        selected = i
        pending = -1
        message = "已选 " + label(i)
    }

    fun label(i: Int) = if (recorded[i]) "采样 ${i+1}" else names[i]

    fun pick(i: Int) {
        if (!ready || i !in 0..2) return
        if (page != Page.PLAY) return select(i)
        val first = pending
        if (first >= 0 && first != i) {
            connect(first,i,emptyList())
        } else {
            select(i)
            pending = if (first == i) -1 else i
            if (!playing) preview()
            message = if (pending >= 0) "再点另一颗星，听它接话" else "已取消接力选择"
        }
    }

    fun connect(source: Int, target: Int, path: List<Point>) {
        if (!ready || page != Page.PLAY || source !in 0..2 || target !in 0..2 || source == target) return
        selected = source
        val next = score.connecting(source,target,path).copy(solo=-1,muted=score.muted.mapIndexed { i,m -> m && i!=source && i!=target })
        val hint = when {
            next.style == 0 -> "原声接龙"
            next.path.isEmpty() -> "上划升调，下划降调"
            else -> "沿手绘轨道变调"
        }
        change(project().copy(score=next),"${label(source)}  →  ${label(target)}  ·  $hint",start=true)
    }

    fun move(i: Int, point: Point) {
        if (page != Page.PLAY) return
        val next = score.moving(i,point)
        if (next != score) edit(next,"已移动声源") else message = "两颗星请留一点距离"
    }

    fun hit(step: Int) {
        if (page != Page.PLAY || step !in 0..7) return
        val v = if (score.hits[step] > 0f) 0f else if (step%2==0) .94f else .68f
        val hits = score.hits.changing(step,v)
        if (hits.none { it > 0f }) { message = "为问句保留一拍"; return }
        change(project().copy(score=score.copy(hits=hits)),"第 ${step+1} 格已更新，回答同步变化",start=true)
    }

    fun open(next: Page) {
        if (recording) return
        pending = -1
        tapTimer?.cancel()
        taps.clear()
        tempoTaps.clear()
        tempoCount = 0
        tapCount = 0
        page = next
        message = when (next) {
            Page.RECORD -> "连录时按提示依次出声  ·  仅在本机处理"
            Page.TAP -> "点下第一拍起计时，敲出两拍短句"
            Page.MIX -> "选择音轨，调整音量或单独试听"
            Page.INFO -> "音频状态"
            Page.PLAY -> "点节拍珠改节奏，拖动星球接龙"
        }
    }

    fun tapTempo() {
        if (!ready || page != Page.MIX) return
        val now = SystemClock.elapsedRealtime()
        if (tempoTaps.isNotEmpty() && now - tempoTaps.last() !in 200L..1200L) tempoTaps.clear()
        tempoTaps += now
        if (tempoTaps.size == 4) {
            val bpm = tempo(tempoTaps)
            if (bpm == null) message = "请按 80 到 125 BPM 再敲四次"
            else edit(score.copy(bpm=bpm),"已跟随你的速度  ·  $bpm BPM")
            tempoTaps.clear()
        } else message = "跟着心里的拍子再点 ${4-tempoTaps.size} 次"
        tempoCount = tempoTaps.size
    }

    fun tap() {
        if (!ready || page != Page.TAP || taps.size >= 16) return
        if (taps.isEmpty()) {
            stop()
            tapTimer = scope.launch {
                delay(120000L / score.bpm)
                val next = score.tapped(taps)
                audio.rewind()
                open(Page.PLAY)
                change(project().copy(score=next),"已录下两拍，听下一句回答",start=true)
            }
        }
        taps.add(SystemClock.elapsedRealtime())
        tapCount = taps.size
        audio.preview(samples[score.call])
    }

    private fun stopPreview() {
        previewJob?.cancel()
        if (previewing) audio.pause()
        previewing = false
    }

    fun preview() {
        if (!ready) return
        stopPreview()
        val sample = samples[selected]
        previewing = true
        audio.preview(sample)
        message = "原声试听  ·  ${label(selected)}"
        previewJob = scope.launch {
            delay(sample.size / 48L + 65)
            previewing = false
            if (playing && !backgrounded) loop?.let(audio::play)
        }
    }

    fun stop() {
        finishPerformance()
        stopPreview()
        playing = false
        audio.pause()
    }

    fun toggle() {
        if (!ready) return
        if (playing) { stop(); message = "已暂停"; return }
        stopPreview()
        playing = true
        if (renderJob?.isActive != true) loop?.let(audio::play) ?: render()
        message = "两拍发问，两拍回答  ·  画弧线改变音高"
    }

    fun toggleMode() {
        if (!ready) return
        spatial = !spatial
        audio.preferSpatial(spatial)
        message = if (spatial) "优先使用三维对象声" else "已选立体声"
    }

    fun preset() {
        if (!ready) return
        change(Project(score,samples.changing(selected,originals[selected]),recorded.changing(selected,false)),"已换回原创音色")
    }

    fun requestRecord(all: Boolean) {
        if (!ready || page != Page.RECORD) return
        takeIndex = selected
        triple = all
        if (app.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            beginRecording()
        } else try {
            app.startActivity(Intent(app,PermissionActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: Exception) { failure("无法请求麦克风，仍可导入或用预置",e) }
    }

    fun permission(granted: Boolean) {
        if (!granted) { message = "未授权麦克风，可用电脑导入或预置音色"; return }
        message = "已授权，准备好再点录音"
    }

    private fun beginRecording() {
        if (!ready || page != Page.RECORD || backgrounded) return
        resumeAfterRecord = playing
        stop()
        recording = true
        micStart = 0
        message = if (triple) "准备好  ·  依次敲桌、拍手、哼唱" else "准备好  ·  亮起后出声"
        val index = takeIndex
        val duration = if (triple) RELAY_MS else SINGLE_MS
        recordingJob = scope.launch {
            try {
                val before = project()
                // Let the last speaker buffer decay before recording a new take.
                delay(550)
                val take = withContext(Dispatchers.IO) {
                    val raw = sampler.record(duration) {
                        val now = SystemClock.elapsedRealtime()
                        scope.launch {
                            if (recording && recordingJob?.isActive == true) {
                                micStart = now
                                message = if (triple) "每格 1.6 秒  ·  亮起后出声" else "正在录制 ${label(index)}"
                            }
                        }
                    }
                    capture(before, raw, index)
                }
                recording = false
                if (take.count > 0) resumeAfterRecord = false
                useCapture(take, index, triple)
            } catch (e: Exception) { failure("没听清，请重试或导入本地声音",e) }
            finally {
                recording = false
                if (!backgrounded && resumeAfterRecord) {
                    playing = true
                    loop?.let(audio::play)
                }
                resumeAfterRecord = false
            }
        }
    }

    fun importSound() = fileAction {
        val before = project()
        val index = selected
        val raw = withContext(Dispatchers.IO) {
            app.getExternalFilesDir(android.os.Environment.DIRECTORY_MUSIC)
                ?.takeIf { it.resolve("pending.pcm").isFile }?.let(::consumeImport)
        }
        if (raw == null) {
            message = "把 1 或 3 个音频拖到 SoundOrbit.cmd，再点导入"
            return@fileAction
        }
        val take = withContext(Dispatchers.Default) { capture(before, raw, index) }
        ioBusy = false
        useCapture(take, index, raw.size == RELAY_MS * 48)
    }

    private fun useCapture(take: Capture, index: Int, all: Boolean) {
        if (take.count == 0) { message = take.detail; return }
        selected = if (all) take.project.score.call else index
        val text = "已采样 ${take.count} 轨  ·  ${take.detail}"
        if (all) {
            open(Page.PLAY)
            audio.rewind()
        }
        change(take.project, text, start = all)
        if (!all && !backgrounded) {
            preview()
            message = text
        }
        Log.i(TAG, "Applied capture tracks=${take.count}")
    }

    fun cancelRecord() {
        resumeAfterRecord = false
        recordingJob?.cancel()
        sampler.cancel()
        message = "已取消录音"
    }

    fun background() {
        backgrounded = true
        stop()
        if (recording) cancelRecord()
        if (page == Page.TAP) open(Page.PLAY)
    }
    fun foreground() { backgrounded = false }

    private fun fileAction(block: suspend () -> Unit) {
        if (!ready || printing || closing) return
        if (page == Page.TAP) open(Page.PLAY)
        ioBusy = true
        scope.launch {
            try { block() }
            catch (e: Exception) { failure("操作失败，原作品仍保留",e) }
            finally { ioBusy = false }
        }
    }

    fun save(i: Int) = fileAction {
        val snapshot = project()
        withContext(Dispatchers.IO) { vault.save(i,snapshot) }
        saved = saved.changing(i,true)
        songs = songs.changing(i,snapshot.score)
        message = "已保存到作品 ${i+1}"
        Log.i(TAG,"Saved slot=$i")
    }
    fun load(i: Int) = fileAction {
        val value = withContext(Dispatchers.IO) { vault.load(i) }
        ioBusy = false
        finishPerformance()
        audio.rewind()
        open(Page.PLAY)
        change(value,"已打开作品 ${i+1}",start=true)
        selected = value.score.call
        Log.i(TAG,"Loaded slot=$i")
    }
    fun delete(i: Int) = fileAction {
        withContext(Dispatchers.IO) { vault.delete(i) }
        saved = saved.changing(i,false)
        songs = songs.changing(i,null)
        message = "已删除作品 ${i+1}，不影响当前演奏"
    }
    fun reset() {
        if (!ready || printing || closing || hasTake) return
        stop()
        audio.rewind()
        history.clear()
        redoStack.clear()
        focusMode = false
        selected = 0
        open(Page.PLAY)
        change(Project(Score(), originals, List(3){false}),"已清空未保存的演奏与录音",remember=false)
    }

    fun export(performance: Boolean = false) = fileAction {
        val take = if (performance) checkNotNull(reel) else null
        message = "正在导出立体声混音"
        val p = project()
        val cached = loop?.reroute(p.score,p.samples)
        val prefix = if (take == null) "SoundOrbit-" else "SoundOrbit-Live-"
        val name = prefix + SimpleDateFormat("yyyyMMdd-HHmmss-SSS",Locale.ROOT).format(Date()) + ".wav"
        withContext(Dispatchers.IO) {
            val resolver = app.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Audio.Media.DISPLAY_NAME,name)
                put(MediaStore.Audio.Media.MIME_TYPE,"audio/wav")
                put(MediaStore.Audio.Media.RELATIVE_PATH,"Music/SoundOrbit")
                put(MediaStore.Audio.Media.IS_PENDING,1)
            }
            val uri = resolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,values) ?: throw IOException()
            try {
                resolver.openOutputStream(uri)?.buffered()?.use {
                    if (take != null) take.wav(it) else Music.wav(cached ?: Music.render(p.score,p.samples),it)
                } ?: throw IOException()
                values.clear()
                values.put(MediaStore.Audio.Media.IS_PENDING,0)
                check(resolver.update(uri,values,null,null) == 1)
            } catch (e: Exception) {
                resolver.delete(uri,null,null)
                throw e
            }
        }
        if (take != null) {
            reel = null
            hasTake = false
            takeSeconds = 0
            focusMode = false
        }
        message = "已导出至 Music/SoundOrbit"
        Log.i(TAG,"Exported $name")
    }
}
