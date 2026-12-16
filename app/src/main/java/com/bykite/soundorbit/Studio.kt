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
val names = listOf("木击","掌声","杯鸣")
enum class Page { PLAY, MIX, RECORD, TAP, INFO }

class Studio(private val app: OrbitApplication) {
    val audio = OrbitAudio { error ->
        previewJob?.cancel()
        previewing = false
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
    private val taps = mutableListOf<Long>()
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
                samples = originals
                message = "拖一颗星到另一颗，或依次点选两颗星"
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
        renderJob?.cancel()
        renderJob = scope.launch {
            try {
                val start = SystemClock.elapsedRealtime()
                val value = loop?.reroute(p.score,p.samples) ?: withContext(renderer) {
                    delay(18)
                    Music.render(p.score,p.samples)
                }
                loop = value
                if (playing && !previewing && !backgrounded && !recording) audio.play(value)
                Log.e(TAG,"Rendered bpm=${p.score.bpm} pair=${p.score.call}>${p.score.reply} frames=${value.score.frames} ms=${SystemClock.elapsedRealtime()-start}")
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
            if (history.size >= 16) history.removeFirst()
            history.addLast(project())
        }
        canUndo = history.isNotEmpty()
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
        if (ready && history.isNotEmpty()) change(history.removeLast(),"已撤销上一步",remember=false)
    }

    private fun select(i: Int) {
        if (!ready || i !in 0..2) return
        selected = i
        pending = -1
        message = "已选 " + label(i)
    }

    fun label(i: Int) = if (recorded[i]) "录音 ${i+1}" else names[i]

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
        change(project().copy(score=next),"${label(source)} 发问  ·  ${label(target)} 回答",start=true)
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
        tapCount = 0
        page = next
        message = when (next) {
            Page.RECORD -> "录音保存在本机，点开始后有 2.2 秒"
            Page.TAP -> "点下第一拍起计时，敲出两拍短句"
            Page.MIX -> "选择音轨，调整音量或单独试听"
            Page.INFO -> "音频状态"
            Page.PLAY -> "点节拍珠改节奏，拖动星球接龙"
        }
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
        message = "前两拍发问，后两拍回答"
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

    fun requestRecord() {
        if (!ready || page != Page.RECORD) return
        takeIndex = selected
        if (app.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            permission(true)
        } else try {
            app.startActivity(Intent(app,PermissionActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: Exception) { failure("无法请求麦克风，仍可用预置音色",e) }
    }

    fun permission(granted: Boolean) {
        if (!granted) { message = "未授权麦克风，仍可用原创音色"; return }
        if (!ready || page != Page.RECORD || backgrounded) { message = "已授权，请再次点开始录音"; return }
        resumeAfterRecord = playing
        stop()
        recording = true
        message = "正在录音  ·  请发出声音"
        val index = takeIndex
        recordingJob = scope.launch {
            try {
                val bpm = score.bpm
                val take = withContext(Dispatchers.IO) { Music.analyze(sampler.record(),bpm) }
                if (take.sample.isEmpty()) {
                    message = "声音太轻，原有音色已保留"
                } else {
                    val rhythm = index == score.call && take.hits.count { it > 0f } >= 2
                    val next = if (rhythm) score.copy(hits=take.hits) else score
                    recording = false
                    selected = index
                    val info = if (rhythm) "已采样，沿用敲击节奏" else if(take.hz > 0) "采样完成  ·  ${take.hz.toInt()} Hz" else "已采样，保留原节奏"
                    change(Project(next,samples.changing(index,take.sample),recorded.changing(index,true)),info)
                    preview()
                    message = info
                }
            } catch (e: Exception) { failure("没有取得有效声音，请重录或用预置",e) }
            finally {
                recording = false
                if (!backgrounded && resumeAfterRecord) {
                    playing = true
                    if (!previewing) loop?.let(audio::play)
                }
            }
        }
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
        if (!ready) return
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
        message = "已保存到作品 ${i+1}"
        Log.e(TAG,"Saved slot=$i")
    }
    fun load(i: Int) = fileAction {
        val value = withContext(Dispatchers.IO) { vault.load(i) }
        ioBusy = false
        audio.rewind()
        change(value,"已打开作品 ${i+1}",start=true)
        selected = value.score.call
        Log.e(TAG,"Loaded slot=$i")
    }
    fun delete(i: Int) = fileAction {
        withContext(Dispatchers.IO) { vault.delete(i) }
        saved = saved.changing(i,false)
        message = "已删除作品 ${i+1}，不影响当前演奏"
    }
    fun reset() {
        if (!ready) return
        stop()
        audio.rewind()
        history.clear()
        selected = 0
        open(Page.PLAY)
        change(Project(Score(), originals, List(3){false}),"已清空未保存的演奏与录音",remember=false)
    }

    fun export() = fileAction {
        message = "正在导出立体声混音"
        val p = project()
        val cached = loop?.reroute(p.score,p.samples)
        val name = "SoundOrbit-" + SimpleDateFormat("yyyyMMdd-HHmmss-SSS",Locale.ROOT).format(Date()) + ".wav"
        withContext(Dispatchers.IO) {
            val music = cached ?: Music.render(p.score,p.samples)
            val resolver = app.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Audio.Media.DISPLAY_NAME,name)
                put(MediaStore.Audio.Media.MIME_TYPE,"audio/wav")
                put(MediaStore.Audio.Media.RELATIVE_PATH,"Music/SoundOrbit")
                put(MediaStore.Audio.Media.IS_PENDING,1)
            }
            val uri = resolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,values) ?: throw IOException()
            try {
                resolver.openOutputStream(uri)?.buffered()?.use { Music.wav(music,it) } ?: throw IOException()
                values.clear()
                values.put(MediaStore.Audio.Media.IS_PENDING,0)
                check(resolver.update(uri,values,null,null) == 1)
            } catch (e: Exception) {
                resolver.delete(uri,null,null)
                throw e
            }
        }
        message = "已导出至 Music/SoundOrbit"
        Log.e(TAG,"Exported $name")
    }
}
