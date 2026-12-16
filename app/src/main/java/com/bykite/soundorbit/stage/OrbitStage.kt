package com.bykite.soundorbit.stage

import android.os.SystemClock
import android.util.Log
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.bykite.soundorbit.*
import com.pico.spatial.core.container.SpatialViewContent
import com.pico.spatial.core.ecs.*
import com.pico.spatial.core.ecs.resource.*
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.EulerAngles
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.ui.design.windows.Toolbar
import com.pico.spatial.ui.design.windows.ToolbarDefaults
import com.pico.spatial.ui.foundation.content.SpatialView
import com.pico.spatial.ui.foundation.gesture.TargetEntity
import com.pico.spatial.ui.foundation.gesture.detectSpatialDragGesture
import com.pico.spatial.ui.foundation.gesture.detectSpatialTapGesture
import com.pico.spatial.ui.geometry.Offset3D
import com.pico.spatial.ui.platform.containers.WindowContainerScope
import kotlinx.coroutines.delay
import kotlin.math.*

private const val TAG = "OrbitStage"
private const val INSTRUMENT_SCALE = 1.17f
private val center = Vector3(0f,-.055f,.158f)
private fun uniform(s: Float) = Vector3(s, s, s)
private fun rgb(r: Float, g: Float, b: Float) = Color4(r, g, b, 1f)
private val amber = rgb(1f, .55f, .18f)
private val pearl = rgb(1f, .88f, .73f)
private val mint = rgb(.33f, .94f, .93f)
private val palette = listOf(amber, pearl, mint)
private val Entity.transform get() = components.get<TransformComponent>()!!

@Composable
fun WindowContainerScope.OrbitStage(modifier: Modifier, studio: Studio, toolbar: @Composable () -> Unit) {
    val context = LocalContext.current
    val scene = remember(studio) { OrbitScene(studio) }
    var ready by remember(scene) { mutableStateOf(false) }
    DisposableEffect(scene) { onDispose { scene.dispose() } }
    LaunchedEffect(ready, scene) {
        while (ready) {
            scene.render()
            delay(if (studio.playing || scene.dragging) 20L else 65L)
        }
    }
    Box(modifier) {
        SpatialView(
            modifier = Modifier.pointerInput(ready) {
                if (ready) detectSpatialDragGesture(
                    context = context,
                    targetedToEntity = TargetEntity.any { scene.isStar(it) },
                    onDragStart = { _, hit -> scene.begin(hit.targetEntity) },
                    onDrag = { scene.drag(it.dragAmount) },
                    onDragEnd = { scene.release(true) },
                    onDragCancel = { scene.release(false) },
                )
            }.pointerInput(ready) {
                if (ready) detectSpatialTapGesture(context, TargetEntity.any { scene.accepts(it) }) {
                    scene.tap(it.targetEntity)
                }
            },
            initial = { content, _ ->
                ready = false
                try {
                    scene.create(content)
                    ready = true
                } catch (e: Exception) {
                    scene.dispose()
                    Log.e(TAG, "Could not mount the spatial instrument", e)
                }
            },
            update = { _, _ -> },
        )
        Toolbar(contentConfiguration = ToolbarDefaults.contentConfiguration(
            enableMaterial = false, backgroundColor = Color.Transparent, cornerSize = 24.dp,
            contentPadding = PaddingValues(0.dp),
        )) { toolbar() }
    }
}

private class OrbitScene(private val studio: Studio) {
    private val entities = mutableListOf<Entity>()
    private val resources = mutableListOf<Resource>()
    private val stars = mutableListOf<Star>()
    private val voices = mutableListOf<Entity>()
    private val sparks = mutableListOf<Entity>()
    private val pins = mutableListOf<Entity>()
    private lateinit var view: SpatialViewContent
    private lateinit var curve: MeshResource
    private lateinit var thread: Entity
    private lateinit var tint: UnlitMaterial
    private lateinit var physics: PhysicsMaterialResource
    private val bounds = BoundingBox(uniform(-.60f), uniform(.60f))
    private var previous: Score? = null
    private var previousLoop: Loop? = null
    private var selection = -1
    // A restored window can attach before the outgoing composition is disposed.
    private val binding = Any()
    private companion object { var owner: Any? = null }
    private var curveReady = true

    private fun <T : Resource> T.keep(): T {
        resources.add(this)
        if (this is MeshResource || this is Material) toGlobal()
        return this
    }

    private fun mesh(model: MeshModel) =
        MeshResource.createWithMeshModel(model, bounds, "orbit_${resources.size}").keep()

    private fun ceramic(color: Color4, metal: Float, rough: Float, emission: Color4, opacity: Float = 1f) =
        PhysicallyBasedMaterial.create(if (opacity < 1f) BlendingMode.TRANSPARENT else BlendingMode.OPAQUE)
            .keep().apply {
                setBaseColor(color)
                setMetallic(metal)
                setRoughness(rough)
                setEmissiveColor(emission)
                if (opacity < 1f) {
                    setOpacity(opacity)
                    setDepthWrite(false)
                }
            }

    private fun luminous(color: Color4) = UnlitMaterial.create(BlendingMode.OPAQUE).keep().apply {
        setBaseColor(color)
        setCullingMode(MaterialCullingMode.NONE)
    }

    private fun add(obj: Entity = Entity(), parent: Entity? = null, position: Vector3 = uniform(0f),
                    size: Float = 1f, angle: EulerAngles = EulerAngles(0f, 0f, 0f)): Entity {
        entities.add(obj)
        obj.components.set(TransformComponent(position, angle, uniform(size)))
        if (parent == null) view.addEntity(obj) else parent.addChild(obj)
        return obj
    }

    private fun Entity.pickable(radius: Float) {
        components.set(InteractableComponent())
        components.set(CollisionComponent(
            collisionShape = listOf(ShapeResource.createSphere(radius).keep()), physicsMaterial = physics))
    }

    private class Star(
        val home: Entity,
        val body: Entity,
        val ring: UnlitMaterial,
        val satellite: Entity,
        val notes: List<Entity>,
        val wave: Entity?,
        val accent: Entity,
        var low: Float = 0f,
        var mid: Float = 0f,
        var high: Float = 0f,
        var pulse: Float = 0f,
        var showAccent: Boolean = false,
    )

    fun create(content: SpatialViewContent) {
        dispose()
        view = content
        physics = PhysicsMaterialResource().keep()
        add().components.set(EnvironmentLightingSettingsComponent(1.32f))
        add(position = Vector3(-.8f, .9f, .8f), angle = EulerAngles(-42f, -43f, 0f))
            .components.set(DirectionalLightComponent(rgb(1f, .91f, .79f), 2.35f, false))
        add(position = Vector3(.7f, .56f, .65f), angle = EulerAngles(-18f, 42f, 0f))
            .components.set(DirectionalLightComponent(rgb(.78f, .92f, 1f), 1.14f, false))
        add(position = Vector3(.38f, .44f, -.46f))
            .components.set(PointLightComponent(rgb(.87f, .96f, 1f), .88f, 1.8f))
        val brass = ceramic(rgb(.98f, .59f, .23f), .58f, .21f, rgb(.13f, .042f, .009f))
        val china = ceramic(rgb(.98f, .88f, .81f), .15f, .23f, rgb(.15f, .13f, .11f))
        val glass = ceramic(rgb(.19f, .68f, .75f), .29f, .12f, rgb(.012f, .11f, .15f), .37f)
        val frost = ceramic(rgb(.8f, .98f, 1f), .3f, .18f, rgb(.36f, .55f, .57f))
        val bead = MeshResource.createSphere(.01f).keep()
        val hot = luminous(rgb(1f, .96f, .86f))
        val score = studio.score
        val instrument = add(position = center, size = INSTRUMENT_SCALE)
        for (i in 0..2) {
            val home = add(parent = instrument, position = score.positions[i].world()).apply { pickable(.094f) }
            val body = add(parent = home)
            val wave = when (i) {
                0 -> {
                    add(ModelEntity(mesh(brass()), brass), body)
                    null
                }
                1 -> {
                    add(ModelEntity(mesh(porcelain()), china), body)
                    null
                }
                else -> {
                    add(ModelEntity(MeshResource.createSphere(.086f).keep(), glass), body)
                    add(ModelEntity(mesh(glassRim()), frost), body)
                    add(ModelEntity(mesh(waveCore()), luminous(mint)), body)
                }
            }
            val ring = luminous(pearl)
            val orbitMesh = mesh(dial(i))
            add(ModelEntity(orbitMesh, ring), home)
            val accent = add(ModelEntity(orbitMesh, hot), home, size = 1.035f)
            val note = ceramic(palette[i], .27f, .20f, when (i) {
                0 -> rgb(.52f, .22f, .048f)
                1 -> rgb(.48f, .37f, .26f)
                else -> rgb(.15f, .57f, .60f)
            })
            val pearls = List(8) { step -> add(ModelEntity(bead, note), home, orbit(i, step / 8f)) }
            val head = add(ModelEntity(bead, hot), home)
            stars.add(Star(home, body, ring, head, pearls, wave, accent))
            voices.add(add(parent = instrument, position = score.positions[i].world()))
        }
        repeat(8) { pins.add(add(parent = instrument).apply { pickable(.021f) }) }
        tint = luminous(mint)
        curve = mesh(pathWire(score, studio.loop))
        thread = add(ModelEntity(curve, tint), instrument)
        repeat(9) { sparks.add(add(ModelEntity(bead, if (it == 0) hot else tint), instrument)) }
        render()
        owner = binding
        studio.audio.attach(voices.toList())
        Log.i(TAG, "Mounted ${entities.size} entities, ${resources.size} resources")
    }

    private fun restyle(s: Score, loop: Loop?) {
        val old = previous
        if (old != null && (s.path != old.path || s.positions != old.positions || s.call != old.call ||
                    s.reply != old.reply || s.hits != old.hits || loop !== previousLoop)) {
            curveReady = try {
                curve.replaceWithMeshModel(pathWire(s, loop), bounds)
            } catch (e: Exception) {
                Log.e(TAG, "Route update failed", e)
                false
            }
        }
        stars.forEachIndexed { i, star ->
            val active = !s.muted[i] && (s.solo < 0 || s.solo == i) && s.gains[i] > 0f
            star.home.transform.setPosition(s.positions[i].world())
            star.ring.setBaseColor(when {
                !active -> rgb(.27f, .26f, .25f)
                i == studio.selected -> palette[i]
                else -> palette[i]
            })
            star.notes.forEachIndexed { step, note ->
                val strength = when (i) {
                    s.call -> s.hits[step]
                    s.reply -> s.hits[(8 - step) % 8]
                    else -> if (step % 2 == 0) .38f else 0f
                }
                note.transform.setScaleVector(uniform(if (active) .26f + strength * .96f else .23f))
            }
        }
        pins.forEachIndexed { step, pin ->
            pin.transform.setPosition(s.positions[s.call].world() + orbit(s.call, step / 8f))
        }
        previous = s
        previousLoop = loop
        selection = studio.selected
    }

    private var lastFrame = -1
    private var idle = false
    private var lastTarget = -1
    private var lastDrag = -1
    private var lastSpeaker = -1

    fun render() {
        if (stars.size != 3 || !stars.first().home.valid) return
        val s = studio.score
        if (dragging && (previous != s || studio.page != Page.PLAY)) release(false)
        val loop = studio.loop
        val changed = s != previous || loop !== previousLoop || selection != studio.selected
        if (changed) restyle(s, loop)
        val playing = studio.playing && loop != null
        val frame = if (playing) studio.audio.frame else 0
        if (!changed && idle && !playing && !dragging) return
        if (!changed && playing && frame == lastFrame && !dragging) return
        lastFrame = if (playing) frame else -1
        idle = !playing && !dragging
        val phase = (frame.toDouble() * 4 / (loop?.score?.frames ?: s.frames) % 1).toFloat()
        val forward = phase < .5f
        val speaker = if (forward) s.call else s.reply
        val activeSpeaker = if (playing) speaker else -1
        val refresh = changed || target != lastTarget || dragIndex != lastDrag || activeSpeaker != lastSpeaker
        for (i in stars.indices) {
            val star = stars[i]
            val spectrum = loop?.bands?.get(i)
            val bin = frame / 480 * 3
            fun level(offset: Int, prior: Float): Float {
                if (!playing || spectrum == null) return 0f
                val now = spectrum.getOrNull(bin + offset) ?: 0f
                val last = spectrum.getOrNull(bin + offset - 3) ?: 0f
                return max(max(now, last), prior * .80f)
            }
            star.low = level(0, star.low)
            star.mid = level(1, star.mid)
            star.high = level(2, star.high)
            star.pulse = max(star.low, max(star.mid, star.high))
            val scale = if (i == target) 1.18f else if (i == dragIndex) .76f else if (i == selection) 1.075f else 1f
            star.body.transform.setScaleVector(uniform(scale * (1f + .13f * star.low + .057f * star.mid)))
            if (i == 0) star.body.transform.setEulerAngles(EulerAngles(-12f, -18f + star.low * 24f, 14f))
            if (i == 1) star.body.transform.setEulerAngles(EulerAngles(-14f, phase * 360f, -22f))
            star.wave?.transform?.setScaleVector(Vector3(1f, .94f + star.mid * .68f + star.high * .46f, 1f))
            val chosen = i == dragIndex || i == target || (i == selection && !dragging)
            val visible = chosen || star.pulse > .26f
            if (refresh || visible != star.showAccent) {
                star.accent.enabled = visible
                star.showAccent = visible
            }
            if (visible) star.accent.transform.setScaleVector(uniform(1.027f + .135f * star.pulse))
            val beat = when (i) {
                s.call -> min(1f, phase * 2)
                s.reply -> if (forward) 0f else 2 - phase * 2
                else -> phase
            }
            val lit = playing && (i == speaker || i != s.call && i != s.reply) &&
                !s.muted[i] && (s.solo < 0 || s.solo == i) && s.gains[i] > 0f && s.hits.any { it > 0f }
            if (refresh) star.satellite.enabled = lit
            if (lit) {
                star.satellite.transform.setPosition(orbit(i, beat))
                star.satellite.transform.setScaleVector(uniform(.75f + .85f * star.pulse))
            }
            if (refresh || i == speaker || i == dragIndex) {
                val source = if (i == dragIndex) cursor else s.at(i, phase)
                voices[i].transform.setPosition(source.world())
            }
        }
        if (target != lastTarget || changed) {
            tint.setBaseColor(palette[if (target >= 0) target else s.reply])
            lastTarget = target
        }
        if (refresh) thread.enabled = !dragging && curveReady
        lastDrag = dragIndex
        lastSpeaker = activeSpeaker
        if (dragging) {
            stars[dragIndex].home.transform.setPosition(cursor.world())
            sparks.forEachIndexed { j, obj ->
                if (refresh) obj.enabled = true
                obj.transform.setPosition(stroke[(stroke.lastIndex * j) / sparks.lastIndex].world())
                if (refresh) obj.transform.setScaleVector(uniform(.32f + .42f * j / sparks.lastIndex))
            }
        } else {
            sparks.forEachIndexed { j, obj ->
                if (refresh) obj.enabled = playing || j == 0
                if (playing || j == 0) {
                    val t = (phase - j * .0055f + 1f) % 1f
                    obj.transform.setPosition(s.route(if (playing) 1f - abs(t * 2 - 1f) else .5f).world())
                    if (j == 0) obj.transform.setScaleVector(uniform(.89f + .60f * stars[speaker].pulse))
                    else if (refresh) obj.transform.setScaleVector(uniform(.55f * (1f - j.toFloat() / sparks.size)))
                }
            }
        }
    }

    private var dragIndex = -1
    private var target = -1
    private var lastRelease = 0L
    private val stroke = mutableListOf<Point>()
    private lateinit var cursor: Point
    private var pointer = uniform(0f)
    val dragging get() = dragIndex >= 0

    fun isStar(e: Entity?) = stars.any { it.home == e }
    fun accepts(e: Entity?) = isStar(e) || pins.contains(e)

    fun tap(e: Entity?) {
        if (dragging || SystemClock.uptimeMillis() - lastRelease < 100L) return
        val i = stars.indexOfFirst { it.home == e }
        if (i >= 0) studio.pick(i) else pins.indexOf(e).takeIf { it >= 0 }?.let(studio::hit)
    }

    fun begin(e: Entity?) {
        val i = stars.indexOfFirst { it.home == e }
        if (i < 0 || !studio.ready || studio.page != Page.PLAY) return
        dragIndex = i
        cursor = studio.score.positions[i]
        pointer = view.convertPosition(center + cursor.world() * INSTRUMENT_SCALE, view.localSpatialCoordinateSpace, ViewCoordinateSpace.Global)
        stroke.clear()
        stroke.add(cursor)
    }

    fun drag(delta: Offset3D) {
        if (!dragging) return
        val p = pointer + Vector3(delta.x, delta.y, delta.z)
        val local = view.convertPosition(p, ViewCoordinateSpace.Global, view.localSpatialCoordinateSpace)
        val v = (local - center) * (1f / INSTRUMENT_SCALE)
        val next = Point((v.x / WIDTH).coerceIn(-1f, 1f), ((v.y - .045f) / HEIGHT).coerceIn(-1f, 1f),
            (v.z / DEPTH).coerceIn(-1f, 1f))
        if (!next.valid()) return
        pointer = p
        cursor = next
        if (stroke.size >= 128) for (i in stroke.lastIndex - 1 downTo 1 step 2) stroke.removeAt(i)
        stroke.add(next)
        val homes = studio.score.positions
        fun distance(i: Int) = hypot((homes[i].x - next.x) * WIDTH, (homes[i].y - next.y) * HEIGHT)
        target = homes.indices.filter { it != dragIndex }.minBy { distance(it) }
            .takeIf { distance(it) < if (it == target) .156f else .130f } ?: -1
    }

    fun release(commit: Boolean) {
        if (!dragging) return
        val i = dragIndex
        val to = target
        dragIndex = -1
        target = -1
        lastRelease = SystemClock.uptimeMillis()
        if (commit) {
            if (to >= 0) {
                stroke.add(studio.score.positions[to])
                studio.connect(i, to, stroke.toList())
            } else studio.move(i, cursor)
        }
        stars[i].home.transform.setPosition(studio.score.positions[i].world())
        idle = false
        lastFrame = -1
    }

    fun dispose() {
        if (owner === binding) {
            owner = null
            studio.audio.detach()
        }
        for (e in entities.asReversed()) runCatching {
            if (e.valid) { e.removeFromParent(); e.destroy() }
        }.onFailure { Log.w(TAG, "Entity release", it) }
        for (resource in resources.asReversed()) runCatching {
            if (resource.valid) resource.close()
        }.onFailure { Log.w(TAG, "Resource release", it) }
        entities.clear()
        resources.clear()
        stars.clear()
        voices.clear()
        sparks.clear()
        pins.clear()
        previous = null
        previousLoop = null
        dragIndex = -1
        target = -1
        curveReady = true
        lastFrame = -1
        lastDrag = -1
        lastSpeaker = -1
        idle = false
    }
}
