package com.bykite.soundorbit

import android.util.Log
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.bykite.soundorbit.stage.OrbitStage
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.foundation.dsl.*
import com.pico.spatial.ui.platform.containers.LocalSpatialNavigator
import com.pico.spatial.ui.platform.containers.WindowContainerScope
import com.pico.spatial.ui.platform.resize.ContainerResizeType

internal object OrbitWindows {
    var libraryOpen by mutableStateOf(false)
    var stageId by mutableStateOf<String?>(null)
    var toggleLibrary: (() -> Unit)? = null
}

private const val LIBRARY = "songbook"
private const val RETURN = "orbit_return"

@Composable
private fun WindowContainerScope.Instrument(id: String) {
    val navigator = LocalSpatialNavigator.current
    val studio = (LocalContext.current.applicationContext as OrbitApplication).studio
    DisposableEffect(id) {
        OrbitWindows.stageId = id
        OrbitWindows.toggleLibrary = {
            try {
                if (OrbitWindows.libraryOpen) navigator.closeWindowContainer(LIBRARY)
                else navigator.openWindowContainer(LIBRARY)
            } catch (e: RuntimeException) { Log.e("SoundOrbit","Window unavailable",e) }
        }
        onDispose {
            if (OrbitWindows.stageId == id) {
                OrbitWindows.stageId = null
                OrbitWindows.toggleLibrary = null
                studio.background()
            }
        }
    }
    LaunchedEffect(id) { studio.foreground() }
    PicoTheme {
        OrbitStage(Modifier.windowConstraints(1440.dp,1100.dp,1440.dp),studio) {
            Console(studio) { OrbitWindows.toggleLibrary?.invoke() }
        }
    }
}

fun mainApp(scope: SpatialAppScope) = with(scope) {
    DefaultWindowContainer { Instrument("orbit") }
    WindowContainer(
        id = RETURN, form = Form.Volumetric,
        defaultSize = WindowContainerSize(width=1440.dp,height=1100.dp,depth=1440.dp),
        resizeType = ContainerResizeType.ContentSize, worldScale = WorldScale.Fixed,
        enableMaterialBackground = false,
        placement = {
            val other = containers.firstOrNull { it.id == LIBRARY }
            if (other == null) Placement.none() else Placement.top(other,16.dp)
        }
    ) { Instrument(RETURN) }
    WindowContainer(
        id = LIBRARY, form = Form.Planar,
        defaultSize = WindowContainerSize(width=900.dp,height=504.dp),
        resizeType = ContainerResizeType.ContentSize, worldScale = WorldScale.Dynamic,
        enableMaterialBackground = false,
        placement = {
            val stage = containers.firstOrNull { it.id == "orbit" || it.id == RETURN }
            if (stage == null) Placement.none() else Placement.bottom(stage,20.dp)
        }
    ) {
        val navigator = LocalSpatialNavigator.current
        val studio = (LocalContext.current.applicationContext as OrbitApplication).studio
        DisposableEffect(Unit) {
            OrbitWindows.libraryOpen = true
            onDispose { OrbitWindows.libraryOpen = false }
        }
        PicoTheme {
            Library(studio, Modifier.windowConstraints(width=900.dp,height=504.dp),
                onClose = { navigator.closeWindowContainer(LIBRARY) },
                onReturn = { navigator.openWindowContainer(RETURN) })
        }
    }
}
