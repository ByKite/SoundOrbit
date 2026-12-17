package com.bykite.soundorbit

import com.bykite.soundorbit.music.Music
import org.junit.Assert.*
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.Rule
import java.io.ByteArrayOutputStream

class RelayTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun repeatedPointsAndUnevenInputProduceEvenTravelInBothDirections() {
        val s = Score()
        val a = s.positions[0]
        val b = s.positions[2]
        val route = s.connecting(0,2,listOf(a,a,a.mix(b,.01f),b,b))
        assertTrue(route.valid())
        assertEquals(33,route.path.size)
        for (i in 0..32) {
            val t = i / 32f
            val pos = route.route(t)
            assertEquals(a.mix(b,t).x,pos.x,.00001f)
            if (i in 1..31) assertEquals(route.at(0,t/2),route.at(2,1-t/2))
            assertEquals(s.positions[1],route.at(1,t))
        }
    }

    @Test fun onlyGeometryCanChangeWithoutResynthesizingTheStems() {
        val score = Score()
        val sources = List(3,Music::preset)
        val loop = Music.render(score,sources)
        val moved = score.moving(0,Point(-.74f,.3f,.2f))
        val shifted = loop.reroute(moved,sources)!!
        assertSame(loop.pcm,shifted.pcm)
        assertSame(loop.bands,shifted.bands)
        assertEquals(moved,shifted.score)
        assertNull(loop.reroute(score.copy(solo=1),sources))
        assertNull(loop.reroute(score,sources.changing(1,Music.preset(0))))
    }

    @Test fun onlyMusicalBendsInvalidateTheAudioCache() {
        val s = Score()
        val raised = s.connecting(0,2,listOf(Point(-.3f,.2f,0f),Point(.3f,.2f,0f)))
        val lowered = s.connecting(0,2,listOf(Point(-.3f,-.7f,0f),Point(.3f,-.7f,0f)))
        val nearLine = s.connecting(0,2,listOf(Point(-.3f,-.1f,0f),Point(.3f,-.12f,0f)))
        assertEquals(1,raised.contour(3))
        assertEquals(-1,lowered.contour(3))
        assertEquals(0,raised.copy(style=0).contour(3))
        val sources = List(3, Music::preset)
        val loop = Music.render(s,sources)
        assertNull(loop.reroute(raised,sources))
        assertNull(loop.reroute(lowered,sources))
        assertSame(loop.pcm,loop.reroute(nearLine,sources)!!.pcm)
    }

    @Test fun incrementalMixMatchesFreshRenderAndNeverMutatesPreviousAudio() {
        val sources = List(3,Music::preset)
        val s = Score()
        val original = Music.render(s,sources)
        val full = original.pcm.map { it.copyOf() }
        val path = s.connecting(0,2,listOf(Point(-.35f,.6f,0f),Point(.35f,.52f,0f)))
        val moved = Music.remix(path,sources,original)
        assertSame(original.pcm[0],moved.pcm[0])
        assertSame(original.bands[1],moved.bands[1])
        assertNotSame(original.pcm[2],moved.pcm[2])
        var previous = moved
        for (next in listOf(path, path.copy(muted=listOf(true,false,false)),s.copy(solo=1),
                s.copy(reply=1),s.copy(tone=1),s.copy(style=2),s.copy(gains=listOf(.4f,.8f,1f)))) {
            val a = Music.remix(next,sources,previous)
            val b = Music.render(next,sources)
            for (i in 0..2) {
                assertTrue(a.pcm[i].contentEquals(b.pcm[i]))
                assertTrue(a.bands[i].contentEquals(b.bands[i]))
                assertTrue(original.pcm[i].contentEquals(full[i]))
            }
            previous=a
        }
    }

    @Test fun tempoResistsOneOutlierAndRejectsImplausibleGestures() {
        assertEquals(100,tempo(listOf(10L,610L,1210L,2150L)))
        assertEquals(125,tempo(listOf(0L,480L,960L,1440L)))
        assertEquals(80,tempo(listOf(0L,750L,1500L,2250L)))
        assertNull(tempo(listOf(1000L,1100L,1200L,1300L)))
        assertNull(tempo(listOf(0L,500L,1000L)))
    }

    @Test fun noSelfRelayOrOverlap() {
        val s = Score()
        assertEquals(s,s.connecting(2,2,emptyList()))
        assertEquals(s,s.moving(1,s.positions[2]))
        assertEquals(s,s.moving(1,Point(0f,Float.NaN,0f)))
        val moved=s.moving(2,Point(.95f,.05f,0f))
        assertNotEquals(s,moved)
        assertEquals(moved.positions[2],moved.route(1f))
    }

    @Test fun changingReceiverKeepsTheDrawnBend() {
        val s = Score().connecting(0,2,listOf(Point(-.25f,-.5f,.2f),Point(.26f,-.42f,.35f)))
        val target = s.connecting(0,1,emptyList())
        assertEquals(target.positions[1],target.route(1f))
        assertEquals(s.path.size,target.path.size)
        val before = s.route(.5f).y - s.positions[0].mix(s.positions[2],.5f).y
        val after = target.route(.5f).y - target.positions[0].mix(target.positions[1],.5f).y
        assertEquals(before,after,.0001f)
        assertEquals(s.hits,target.hits)
    }

    @Test fun lastValidTapAndMicHitStayInTheLastCell() {
        val expected = listOf(0,7)
        val taps = Score().tapped(listOf(0,1150))
        assertEquals(expected,taps.hits.indices.filter { taps.hits[it] > 0 })
        assertEquals(0f,Score().tapped(listOf(0,1200)).hits.last(),0f)
        val input = FloatArray(100800)
        val x = Music.preset(0)
        for (index in listOf(12000,67200)) x.copyInto(input,index)
        val take = Music.analyze(input)
        assertEquals(expected,take.hits.indices.filter { take.hits[it] > 0 })
    }

    @Test fun quantizeOffsetsAndDuplicateTaps() {
        val s=Score().tapped(listOf(234L,235L,679L,1144L,1436L))
        assertEquals(listOf(0,3,6),s.hits.indices.filter { s.hits[it] > 0 })
        assertTrue(s.hits[0] > s.hits[6] && s.hits[6] > s.hits[3])
    }

    @Test fun saveRecordedGestureRestoreThenRenderIdenticalMix() {
        val kit=List(3) { Music.preset(it) }
        val mic = FloatArray(105600)
        for ((j,p) in listOf(4800,26400,48000).withIndex()) {
            val x=kit[0]
            for (i in 0 until minOf(15500,x.size)) mic[p+i]=x[i]*(1f-.2f*j)
        }
        val t=Music.analyze(mic)
        assertTrue(t.sample.isNotEmpty())
        assertEquals(listOf(0,3,6),t.hits.indices.filter { t.hits[it]>0 })
        val s=Score(hits=t.hits).connecting(0,2,listOf(Point(-.3f,.07f,.1f),Point(.15f,-.42f,.2f)))
        val p=Project(s,kit.changing(0,t.sample),listOf(true,false,false))
        val vault=Vault(folder.root)
        vault.save(2,p)
        fun render(proj:Project) = ByteArrayOutputStream().also { Music.wav(Music.render(proj.score,proj.samples),it) }.toByteArray()
        val a=render(p)
        val b=render(vault.load(2))
        assertArrayEquals(a,b)
        assertEquals(44+4*s.frames,a.size)
        assertFalse(render(p.copy(score=s.copy(reply=1,path=emptyList()))).contentEquals(b))
    }
}
