package com.bykite.soundorbit

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pico.spatial.ui.design.Text
import kotlinx.coroutines.delay
import kotlin.math.*

private val white = Color(0xFFFFFAF2)
private val quiet = Color(0xFFD2DBE5)
private val mint = Color(0xFF8CEADA)
private val coral = Color(0xFFFFAC97)
private val ink = Color(0xFF122330)
private val lines = Color(0x42BDD4EA)
private val colors = listOf(Color(0xFFFFC77F),Color(0xFFFFDED0),mint)
private val corner = RoundedCornerShape(34.dp)

private fun Modifier.panel() = clip(corner)
    .background(Brush.linearGradient(listOf(Color(0xF02B3846),Color(0xF51D2232),Color(0xEF102D34))))
    .border(1.25.dp,Brush.linearGradient(listOf(Color(0x98E9F5FC),lines,Color(0x648CEADA))),corner)

@Composable
private fun Label(s:String, color:Color=white, size:Int=20, strong:Boolean=false, modifier:Modifier=Modifier) {
    Text(s,color=color,fontSize=size.sp,fontWeight=if(strong) FontWeight.SemiBold else FontWeight.Normal,
        maxLines=1,overflow=TextOverflow.Ellipsis,modifier=modifier)
}

@Composable
private fun Key(text:String, on:Boolean=false, color:Color=mint, enabled:Boolean=true, onTap:()->Unit) {
    val shape = RoundedCornerShape(19.dp)
    Box(Modifier.height(55.dp).clip(shape)
        .background(if (on && enabled) color else if (enabled) Color(0x16FFFFFF) else Color(0x07FFFFFF))
        .semantics { selected = on }
        .clickable(enabled=enabled,role=Role.Button,onClick=onTap)
        .padding(horizontal=17.dp),contentAlignment=Alignment.Center) {
        Label(text,if (!enabled) quiet.copy(alpha=.53f) else if (on) ink else white,20,on)
    }
}

@Composable
private fun Logo() {
    Canvas(Modifier.size(39.dp)) {
        val a = size.width * .43f
        val b = size.height * .23f
        fun at(t: Double): Offset {
            val x = (a*cos(t)).toFloat()
            val y = (b*sin(t)).toFloat()
            return center + Offset(.866f*x+.5f*y,-.5f*x+.866f*y)
        }
        for (i in 0..47) drawLine(if(i<24) mint else colors[0], at(i*PI/24), at((i+1)*PI/24), 1.7.dp.toPx())
        drawCircle(colors[0],4.dp.toPx(),at(3.6))
        drawCircle(mint,4.dp.toPx(),at(.35))
        drawCircle(white,4.dp.toPx())
    }
}

@Composable
private fun Styles(s:Studio) {
    Row(Modifier.clip(corner).background(Color(0x46000815)).padding(3.dp),
        verticalAlignment=Alignment.CenterVertically) {
        styles.forEachIndexed { i, name ->
            val on = s.score.style == i
            Box(Modifier.width(74.dp).height(44.dp).clip(corner)
                .background(if (on) Color(0x33BFE9EC) else Color.Transparent)
                .semantics { selected = on }.clickable(enabled=s.ready,role=Role.Button) { s.style(i) },
                contentAlignment=Alignment.Center) {
                Label(name,if(on) mint else quiet,19,on)
            }
        }
    }
}

@Composable
private fun Transport(s:Studio) {
    var bar by remember { mutableIntStateOf(-1) }
    var phase by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(s.playing, s.previewing, s.loop) {
        val loop = s.loop
        if (!s.playing || s.previewing || loop == null) { bar = -1; phase = 0f; return@LaunchedEffect }
        while (true) {
            val now = s.audio.head
            val part = s.audio.audible(now)
            val pos = if (part == null) 0f else part.index(now) * 4f / part.frames
            bar = pos.toInt() % 4
            phase = pos % 1f
            delay(40)
        }
    }
    Row(Modifier.height(60.dp).clip(corner).background(mint)
        .clickable(enabled=s.ready && s.loop!=null && s.page!=Page.TAP, role=Role.Button) { s.toggle() }
        .padding(horizontal=17.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)) {
        Canvas(Modifier.size(23.dp)) {
            for (k in 0..3) {
                val x = size.width*(k+.5f)/4
                val h = size.height * (if (k == bar) .47f - .25f*phase else if (bar<0) listOf(.17f,.39f,.26f,.12f)[k] else .12f)
                drawLine(ink, Offset(x,center.y-h), Offset(x,center.y+h), 3.dp.toPx(), StrokeCap.Round)
            }
        }
        Label(if(s.playing) "暂停" else "播放",ink,22,true)
    }
}

@Composable
private fun Track(s:Studio,i:Int) {
    val current = s.selected == i
    val disabled = s.score.muted[i] || (s.score.solo >= 0 && s.score.solo != i)
    val color = colors[i].copy(alpha=if (disabled) .43f else 1f)
    val samples = s.samples.getOrNull(i)
    val envelope = remember(samples) {
        FloatArray(13) { k ->
            var peak = 0f
            if (samples != null) for (j in k*samples.size/13 until (k+1)*samples.size/13 step 8)
                peak = max(peak,abs(samples[j]))
            sqrt(peak)
        }
    }
    val shape = RoundedCornerShape(18.dp)
    Row(Modifier.width(151.dp).height(62.dp).clip(shape).background(if(current) color.copy(alpha=.15f) else Color.Transparent)
        .border(if(current) 2.dp else 1.dp,if(current) color else lines,shape)
        .semantics { selected = current }
        .clickable(enabled=s.ready, role=Role.Button) { s.pick(i) }
        .padding(horizontal=12.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)) {
        Canvas(Modifier.width(46.dp).height(34.dp)) {
            envelope.forEachIndexed { j,h ->
                val x = (j+.5f)*size.width/envelope.size
                val r = max(1.2f,h*size.height*.49f)
                drawLine(color,Offset(x,center.y-r),Offset(x,center.y+r),2.dp.toPx(),StrokeCap.Round)
            }
        }
        Column {
            Label(s.label(i),color,20,true)
            Label(when {
                s.pending==i -> "待接龙"
                disabled || s.score.gains[i]==0f -> "静音"
                i==s.score.solo -> "独奏"
                i==s.score.call -> "发问"
                i==s.score.reply -> "回答"
                else -> "伴奏"
            },if (s.pending==i) color else quiet,16)
        }
    }
}

@Composable
private fun Steps(s: Studio) {
    val score = s.score
    var active by remember { mutableIntStateOf(-1) }
    var answer by remember { mutableStateOf(false) }
    LaunchedEffect(s.playing,s.previewing,s.loop) {
        val loop = s.loop
        if (loop == null || !s.playing || s.previewing) { active = -1; return@LaunchedEffect }
        while (true) {
            val now = s.audio.head
            val part = s.audio.audible(now)
            val tick = if (part == null) 0 else (part.index(now)*64/part.frames)%16
            active = tick%8
            answer = tick>=8
            delay(32)
        }
    }
    Row(Modifier.height(56.dp),verticalAlignment=Alignment.CenterVertically) {
        score.hits.forEachIndexed { j, v ->
            val accent = colors[if (answer && active>=0) score.reply else score.call]
            val lit = active==j
            Box(Modifier.size(53.dp).padding(horizontal=2.dp,vertical=1.dp)
                .clip(RoundedCornerShape(14.dp)).background(if(lit) accent.copy(alpha=.22f) else Color(0x0EFFFFFF))
                .semantics { contentDescription="第${j+1}格"; selected=v>0 }
                .clickable(enabled=s.ready,role=Role.Button) { s.hit(j) }) {
                Canvas(Modifier.fillMaxSize()) {
                    val radius = (3+9*v).dp.toPx()
                    val bend = if (v > 0) score.contour(j) else 0
                    if (bend != 0) {
                        val y = center.y-bend*17.dp.toPx()
                        for (side in -1..1 step 2) drawLine(colors[score.reply],Offset(center.x+side*5.dp.toPx(),y),
                            Offset(center.x,y-bend*4.dp.toPx()),2.dp.toPx(),StrokeCap.Round)
                    }
                    if (lit) drawCircle(accent.copy(alpha=.19f),radius+5.dp.toPx())
                    drawCircle(if (v>0) accent else quiet.copy(alpha=.55f),radius)
                    if (v>0) drawCircle(white.copy(alpha=.68f), radius*.23f, center-Offset(radius*.25f,radius*.32f))
                    if (lit) drawLine(accent,Offset(center.x-8.dp.toPx(),size.height-3.dp.toPx()),
                        Offset(center.x+8.dp.toPx(),size.height-3.dp.toPx()),2.dp.toPx(),StrokeCap.Round)
                }
            }
            if (j==3) Spacer(Modifier.width(7.dp))
        }
    }
}

@Composable
private fun Recording(s: Studio) {
    val start = s.micStart
    var elapsed by remember(start) { mutableLongStateOf(0) }
    val length = if (s.triple) RELAY_MS else SINGLE_MS
    LaunchedEffect(start) {
        if (start > 0) while (elapsed < length) {
            elapsed = (android.os.SystemClock.elapsedRealtime() - start).coerceAtLeast(0L)
            delay(27)
        }
    }
    val count = if (s.triple) 3 else 1
    val width = length / count
    val next = elapsed / width
    for (j in 0 until count) {
        val color = colors[if (s.triple) j else s.selected]
        val lit = start != 0L && j.toLong() == next
        val name = if (s.triple) listOf("敲几下桌子","拍一下手","哼一个音")[j] else "发出声音"
        Box(Modifier.width(if(s.triple) 294.dp else 878.dp).height(54.dp).clip(corner)
            .background(if(lit) color else Color(0x19FFFFFF)), contentAlignment=Alignment.Center) {
            Canvas(Modifier.fillMaxSize()) {
                val t = (elapsed.toFloat()/width - j).coerceIn(0f,1f)
                drawLine(if (lit) ink else color,Offset(0f,size.height-3.dp.toPx()),
                    Offset(size.width*t,size.height-3.dp.toPx()),6.dp.toPx())
            }
            Label(when {
                start == 0L -> "准备  ·  $name"
                lit -> name
                j < next -> "已结束"
                else -> "稍后  ·  $name"
            },if(lit) ink else quiet,21,true)
        }
    }
    Key("取消录音",true,coral) { s.cancelRecord() }
}

@Composable
private fun PerformanceBar(s: Studio) {
    var discard by remember(s.hasTake) { mutableStateOf(false) }
    Row(Modifier.panel().padding(horizontal=19.dp,vertical=12.dp),
        horizontalArrangement=Arrangement.spacedBy(15.dp),verticalAlignment=Alignment.CenterVertically) {
        Logo()
        Transport(s)
        Styles(s)
        val score = s.score
        Key("换回答",enabled=s.ready) { s.connect(score.call,3-score.call-score.reply,emptyList()) }
        when {
            s.closing -> Label("正在收尾",quiet)
            s.printing -> {
                Label("REC   ${s.takeSeconds} / 90 秒",coral,19,true)
                Key("结束录制",true,coral) { s.finishPerformance() }
            }
            s.hasTake -> {
                Label(if (s.ioBusy) "导出中" else "${s.takeSeconds} 秒",quiet)
                Key("导出演出",true,mint,s.ready) { s.export(performance=true) }
                Key(if(discard) "确认丢弃" else "丢弃",discard,coral,s.ready) {
                    if(discard) s.discardTake() else discard=true
                }
                if (discard) Key("取消") { discard=false }
            }
            else -> {
                Key("录制演奏",true,coral,s.ready && s.playing && !s.previewing) { s.beginPerformance() }
                Key("回到创作") { s.focus() }
            }
        }
    }
}

@Composable
fun Console(s:Studio, library:()->Unit) {
    if (s.focusMode) { PerformanceBar(s); return }
    var mode by remember { mutableStateOf("准备中") }
    var diag by remember { mutableStateOf("") }
    LaunchedEffect(s) {
        while (true) {
            mode = s.audio.mode
            if (s.page==Page.INFO) diag = s.audio.diagnostic
            delay(300)
        }
    }
    val p = s.page
    val score = s.score
    val i = s.selected
    val t = colors[i]
    Column(Modifier.width(1160.dp).panel().padding(horizontal=22.dp,vertical=13.dp),
        verticalArrangement=Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(14.dp)) {
            Logo()
            Label("声 轨",white,25,true)
            Label("SOUND  ORBIT",mint,14,true)
            Box(Modifier.width(1.dp).height(21.dp).background(lines))
            Label(s.message,if(s.recording) coral else quiet,18,modifier=Modifier.weight(1f))
            if (p != Page.TAP) Styles(s)
            Label("${score.bpm} BPM",white,17,true)
            Label(if(s.playing || s.previewing) mode else "音频设置",mint,18,true,
                Modifier.clip(corner).clickable(enabled=s.ready,role=Role.Button) { s.open(if(p==Page.INFO) Page.PLAY else Page.INFO) }
                    .padding(horizontal=6.dp,vertical=12.dp))
        }
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween,verticalAlignment=Alignment.CenterVertically) {
            Transport(s)
            for (j in 0..2) Track(s,j)
            Key("采样",p==Page.RECORD,coral,s.ready) { s.open(if(p==Page.RECORD) Page.PLAY else Page.RECORD) }
            Key("混音",p==Page.MIX,t,s.ready) { s.open(if(p==Page.MIX) Page.PLAY else Page.MIX) }
            Key("作品匣",OrbitWindows.libraryOpen,mint,s.ready,library)
            Key("演出",true,colors[0],s.ready && p!=Page.TAP) {
                if (OrbitWindows.libraryOpen) library()
                s.focus()
            }
        }
        Row(Modifier.fillMaxWidth().height(58.dp),horizontalArrangement=Arrangement.SpaceBetween,verticalAlignment=Alignment.CenterVertically) {
            when (p) {
                Page.PLAY -> {
                    Steps(s)
                    Key("敲两拍",enabled=s.ready) { s.open(Page.TAP) }
                    Key("听原声",s.previewing,t,s.ready) { s.preview() }
                    Key("换回答",enabled=s.ready) { s.connect(score.call,3-score.call-score.reply,emptyList()) }
                    Key("撤销",enabled=s.canUndo && s.ready) { s.undo() }
                    Key("重做",enabled=s.canRedo && s.ready) { s.redo() }
                }
                Page.MIX -> {
                    val gain=score.gains[i]
                    Key("静音",score.muted[i],t) { s.edit(score.copy(solo=if(score.solo==i) -1 else score.solo, muted=score.muted.changing(i,!score.muted[i])),"音轨开关已更新") }
                    Key("独奏",score.solo==i,t) { s.edit(score.copy(solo=if(score.solo==i) -1 else i, muted=score.muted.changing(i,false)),"独奏设置已更新") }
                    Key("−",enabled=gain>.01f) { s.edit(score.copy(gains=score.gains.changing(i,max(0f,gain-.125f))),"音量已减小") }
                    Label("音量 ${(gain*100).roundToInt()}%",t,17)
                    Key("＋",enabled=gain<1.25f) { s.edit(score.copy(gains=score.gains.changing(i,min(1.25f,gain+.125f))),"音量已增加") }
                    Key("慢",enabled=score.bpm>80) { s.edit(score.copy(bpm=max(80,score.bpm-5)),"速度已更新") }
                    Key("快",enabled=score.bpm<125) { s.edit(score.copy(bpm=min(125,score.bpm+5)),"速度已更新") }
                    Key(if (s.tempoCount==0) "敲定速度" else "定速 ${s.tempoCount}/4",s.tempoCount>0,t,s.ready) { s.tapTempo() }
                    Key("延音",score.sustain,t,s.ready) {
                        s.edit(score.copy(sustain=!score.sustain),if(score.sustain) "已关闭延音" else "将有音高的采样拉长至 1.5 倍")
                    }
                    Key(listOf("低音区","原音区","高音区")[score.tone+1]) {
                        s.edit(score.copy(tone=if(score.tone==1) -1 else score.tone+1),"仅对有稳定音高的旋律生效")
                    }
                    Key("完成",true) { s.open(Page.PLAY) }
                }
                Page.RECORD -> if (s.recording) Recording(s) else {
                    Key("连录三声",true,coral,s.ready) { s.requestRecord(true) }
                    Key("单声录音",enabled=s.ready) { s.requestRecord(false) }
                    Label("替换  ${s.label(i)}",t,18,true)
                    Key("电脑导入",enabled=s.ready) { s.importSound() }
                    Key("听原声",s.previewing,t,s.ready) { s.preview() }
                    Key("还原预置",enabled=s.ready && s.recorded[i]) { s.preset() }
                    Key("完成",true,mint,s.ready) { s.open(Page.PLAY) }
                }
                Page.TAP -> {
                    Label("用 ${s.label(score.call)} 打节奏",colors[score.call],19)
                    Box(Modifier.width(510.dp).height(56.dp).clip(corner).background(colors[score.call])
                        .clickable(role=Role.Button) { s.tap() },contentAlignment=Alignment.Center) {
                        Label(if(s.tapCount==0) "点击敲击" else "已敲 ${s.tapCount} 次",ink,21,true)
                    }
                    Key("取消") { s.open(Page.PLAY) }
                }
                Page.INFO -> {
                    Label("${mode}  ·  ${diag.ifBlank { "播放后查看输出" }}",quiet,17,modifier=Modifier.width(495.dp))
                    Key(if (s.spatial) "切到立体声" else "优先空间声") { s.toggleMode() }
                    Key("完成",true) { s.open(Page.PLAY) }
                }
            }
        }
    }
}

@Composable
fun Library(s:Studio,modifier:Modifier,onClose:()->Unit,onReturn:()->Unit) {
    var confirm by remember { mutableStateOf("") }
    Column(modifier.panel().padding(25.dp),verticalArrangement=Arrangement.SpaceBetween) {
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween,verticalAlignment=Alignment.CenterVertically) {
            Label("作品匣   /   本机",white,25,true)
            Label(s.message,quiet,16,modifier=Modifier.width(360.dp))
            Key("导出 WAV",true,mint,s.ready) { confirm=""; s.export() }
            if(OrbitWindows.stageId==null) Key("打开乐器",true,onTap=onReturn) else Key("收起",onTap=onClose)
        }
        for(i in 0..3) {
            val occupied = s.saved[i]
            Row(Modifier.fillMaxWidth().height(62.dp).clip(RoundedCornerShape(16.dp)).background(Color(0x0CFFFFFF))
                .padding(horizontal=12.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                Label("0${i+1}",mint,19,true)
                val score = s.songs[i]
                if (score != null) {
                    Canvas(Modifier.width(130.dp).height(41.dp)) {
                        for ((j, hit) in score.hits.withIndex()) {
                            val r = (2 + hit * 4).dp.toPx()
                            val x = size.width * (j + .5f) / 8f
                            val c = if (hit > 0f) colors[score.call] else lines
                            drawCircle(c,r,Offset(x,size.height*.26f))
                            drawCircle(if(hit>0f) colors[score.reply] else lines,r,Offset(x,size.height*.74f))
                        }
                    }
                    Column(Modifier.weight(1f)) {
                        Label("${styles[score.style]}   ·   ${score.bpm} BPM",white,19,true)
                        Label("0${score.call+1}  →  0${score.reply+1}    " + if(score.path.isEmpty()) "弧线" else "手绘轨道",quiet,16)
                    }
                } else Label(if (occupied) "文件损坏" else "空位置",quiet,18,modifier=Modifier.weight(1f))
                Key(if(confirm=="s$i") "确认覆盖" else if(occupied) "覆盖" else "保存",!occupied,mint,s.ready) {
                    if(!occupied || confirm=="s$i") { s.save(i); confirm="" } else confirm="s$i"
                }
                Key("打开",enabled=score != null && s.ready) { confirm=""; s.load(i) }
                Key(if(confirm=="d$i") "确认删除" else "删除",confirm=="d$i",coral,occupied && s.ready) {
                    if(confirm=="d$i") { s.delete(i); confirm="" } else confirm="d$i"
                }
            }
        }
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween,verticalAlignment=Alignment.CenterVertically) {
            Key(if(confirm=="clear") "确认清空" else "新演奏",confirm=="clear",coral,s.ready) {
                if(confirm=="clear") { s.reset(); confirm="" } else confirm="clear"
            }
            Label("导出当前混音，含所用录音  ·  Music/SoundOrbit",quiet,16)
        }
    }
}
