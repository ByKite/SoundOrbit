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

private val white = Color(0xFFF8F4ED)
private val quiet = Color(0xFFC5D1D4)
private val mint = Color(0xFF89E2D9)
private val coral = Color(0xFFFF9C85)
private val ink = Color(0xFF11202A)
private val lines = Color(0x33C0D5DF)
private val colors = listOf(Color(0xFFFFBD77),Color(0xFFF2E0CA),mint)
private val corner = RoundedCornerShape(30.dp)

private fun Modifier.panel() = clip(corner)
    .background(Brush.linearGradient(listOf(Color(0xF3222E38),Color(0xF50F1921))))
    .border(1.dp,lines,corner)

@Composable
private fun Label(s:String, color:Color=white, size:Int=19, strong:Boolean=false, modifier:Modifier=Modifier) {
    Text(s,color=color,fontSize=size.sp,fontWeight=if(strong) FontWeight.SemiBold else FontWeight.Normal,
        maxLines=1,overflow=TextOverflow.Ellipsis,modifier=modifier)
}

@Composable
private fun Key(text:String, on:Boolean=false, color:Color=mint, enabled:Boolean=true, onTap:()->Unit) {
    val shape = RoundedCornerShape(17.dp)
    Box(Modifier.height(52.dp).clip(shape)
        .background(if (on && enabled) color else if (enabled) Color(0x14FFFFFF) else Color(0x09FFFFFF))
        .semantics { selected = on }
        .clickable(enabled=enabled,role=Role.Button,onClick=onTap)
        .padding(horizontal=17.dp),contentAlignment=Alignment.Center) {
        Label(text,if (!enabled) quiet.copy(alpha=.46f) else if (on) ink else white,19,on)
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
    Row(Modifier.width(146.dp).height(56.dp).clip(shape).background(if(current) color.copy(alpha=.11f) else Color.Transparent)
        .border(1.dp,if(current) color else lines,shape)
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
            Label(s.label(i),color,18,true)
            Label(when {
                disabled -> "静音"
                i==s.score.solo -> "独奏"
                i==s.score.call -> "发问"
                i==s.score.reply -> "回答"
                else -> "伴奏"
            },quiet,14)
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
            val tick = (s.audio.frame.toLong()*64/loop.score.frames%16).toInt()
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
                    val radius = (3+8*v).dp.toPx()
                    if (lit) drawCircle(accent.copy(alpha=.19f),radius+5.dp.toPx())
                    drawCircle(if (v>0) accent else quiet.copy(alpha=.55f),radius)
                }
            }
            if (j==3) Spacer(Modifier.width(7.dp))
        }
    }
}

@Composable
fun Console(s:Studio, library:()->Unit) {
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
    Column(Modifier.width(1080.dp).panel().padding(horizontal=22.dp,vertical=14.dp),
        verticalArrangement=Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.SpaceBetween) {
            Row(horizontalArrangement=Arrangement.spacedBy(13.dp),verticalAlignment=Alignment.CenterVertically) {
                Label("声 轨",white,24,true)
                Label("SOUND  ORBIT",mint,14,true)
                Box(Modifier.width(1.dp).height(19.dp).background(lines))
                Label(s.message,if(s.recording) coral else quiet,17)
            }
            Row(horizontalArrangement=Arrangement.spacedBy(18.dp),verticalAlignment=Alignment.CenterVertically) {
                Label("${score.bpm} BPM    4 / 4",quiet,16)
                Label(if(s.playing || s.previewing) mode else "音频设置", mint,17,true,
                    Modifier.clickable(enabled=!s.recording,role=Role.Button) { s.open(if(p==Page.INFO) Page.PLAY else Page.INFO) }
                        .padding(horizontal=5.dp,vertical=6.dp))
            }
        }
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween,verticalAlignment=Alignment.CenterVertically) {
            Key(if(s.playing) "暂停" else "播放",true,mint,s.ready && s.loop!=null && p!=Page.TAP) { s.toggle() }
            for (j in 0..2) Track(s,j)
            Key("采样",p==Page.RECORD,coral,s.ready) { s.open(if(p==Page.RECORD) Page.PLAY else Page.RECORD) }
            Key("混音",p==Page.MIX,t,s.ready) { s.open(if(p==Page.MIX) Page.PLAY else Page.MIX) }
            Key("作品匣",OrbitWindows.libraryOpen,mint,s.ready,library)
        }
        Row(Modifier.fillMaxWidth().height(58.dp),horizontalArrangement=Arrangement.SpaceBetween,verticalAlignment=Alignment.CenterVertically) {
            when (p) {
                Page.PLAY -> {
                    Steps(s)
                    Key("敲两拍",enabled=s.ready) { s.open(Page.TAP) }
                    Key("听原声",s.previewing,t,s.ready) { s.preview() }
                    Key("换回答",enabled=s.ready) { s.connect(score.call,3-score.call-score.reply,emptyList()) }
                    Key("撤销",enabled=s.canUndo && s.ready) { s.undo() }
                }
                Page.MIX -> {
                    val gain=score.gains[i]
                    Key("静音",score.muted[i],t) { s.edit(score.copy(muted=score.muted.changing(i,!score.muted[i])),"音轨开关已更新") }
                    Key("独奏",score.solo==i,t) { s.edit(score.copy(solo=if(score.solo==i) -1 else i),"独奏设置已更新") }
                    Key("−",enabled=gain>.01f) { s.edit(score.copy(gains=score.gains.changing(i,max(0f,gain-.125f))),"音量已减小") }
                    Label("音量 ${(gain*100).roundToInt()}%",t,17)
                    Key("＋",enabled=gain<1.25f) { s.edit(score.copy(gains=score.gains.changing(i,min(1.25f,gain+.125f))),"音量已增加") }
                    Key("慢",enabled=score.bpm>80) { s.edit(score.copy(bpm=score.bpm-5),"速度已更新") }
                    Key("快",enabled=score.bpm<125) { s.edit(score.copy(bpm=score.bpm+5),"速度已更新") }
                    Key(listOf("低音区","原音区","高音区")[score.tone+1]) {
                        s.edit(score.copy(tone=if(score.tone==1) -1 else score.tone+1),"仅对有稳定音高的旋律生效")
                    }
                    Key("完成",true) { s.open(Page.PLAY) }
                }
                Page.RECORD -> {
                    Label("选一轨替换  ·  不上传，保存作品才保留录音",quiet,17)
                    Key(if(s.recording) "停止并丢弃" else "开始录音",true,coral) {
                        if(s.recording) s.cancelRecord() else s.requestRecord()
                    }
                    Key("听原声",enabled=s.ready) { s.preview() }
                    Key("还原预置",enabled=s.ready && s.recorded[i]) { s.preset() }
                    Key("完成",enabled=s.ready) { s.open(Page.PLAY) }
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
                Label(if(occupied) "三轨作品" else "空位置",if(occupied) white else quiet,18,modifier=Modifier.weight(1f))
                Key(if(confirm=="s$i") "确认覆盖" else if(occupied) "覆盖" else "保存",!occupied,mint,s.ready) {
                    if(!occupied || confirm=="s$i") { s.save(i); confirm="" } else confirm="s$i"
                }
                Key("打开",enabled=occupied && s.ready) { confirm=""; s.load(i) }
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
