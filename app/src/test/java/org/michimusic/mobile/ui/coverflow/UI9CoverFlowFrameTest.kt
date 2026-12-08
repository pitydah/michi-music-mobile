package org.michimusic.mobile.ui.coverflow

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.michimusic.mobile.ui.theme.AeroCoverFlowReflection
import org.michimusic.mobile.ui.theme.aeroCoverFlowFrame
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = android.app.Application::class)
class UI9CoverFlowFrameTest {
    @get:Rule val compose = createComposeRule()

    @Test fun continuousOffsetsWithinFrameTierDoNotRecomposeFrameConsumer() {
        val offset = mutableFloatStateOf(0f)
        var compositions = 0
        compose.setContent {
            val reader = remember { { offset.floatValue } }
            val frame = rememberUI9CoverFlowFrame(reader, AeroCoverFlowReflection.NORMAL, false, false)
            val spec = frame.value
            SideEffect { compositions++ }
            Box(Modifier.size(100.dp).graphicsLayer {
                rotationY = coverFlowGeometry(reader(), false).rotationY
                shadowElevation = spec.shadowElevationDp
            })
        }
        compose.waitForIdle()
        val baseline = compose.runOnIdle { compositions }
        for (step in 1..9) {
            compose.runOnIdle { offset.floatValue = step * .04f }
            compose.waitForIdle()
        }
        compose.runOnIdle { assertEquals(baseline, compositions); offset.floatValue = .75f }
        compose.waitForIdle()
        compose.runOnIdle { assertTrue(compositions > baseline) }
    }

    @Test fun frameTiersPreserveCanonicalGeometryAcrossModes() {
        val offset = mutableFloatStateOf(0f)
        val reduced = androidx.compose.runtime.mutableStateOf(false)
        val contrast = androidx.compose.runtime.mutableStateOf(false)
        val mode = androidx.compose.runtime.mutableStateOf(AeroCoverFlowReflection.NORMAL)
        var observed: org.michimusic.mobile.ui.theme.AeroCoverFlowFrameSpec? = null
        compose.setContent {
            val reader = remember { { offset.floatValue } }
            val spec = rememberUI9CoverFlowFrame(reader, mode.value, reduced.value, contrast.value).value
            SideEffect { observed = spec }
        }
        for (m in AeroCoverFlowReflection.entries) for (r in listOf(false,true)) for (c in listOf(false,true)) {
            for (o in listOf(-1f,-.5f,-.49f,0f,.49f,.5f,1f)) {
                compose.runOnIdle { mode.value=m; reduced.value=r; contrast.value=c; offset.floatValue=o }
                compose.waitForIdle()
                compose.runOnIdle { assertEquals(aeroCoverFlowFrame(m,coverFlowGeometry(o,r).raised,r,c), observed) }
            }
        }
    }
}
