package org.michimusic.mobile.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp

/** A lazy musical list with a scrollable header and a bounded action region.
 * The actions stay reachable even when large fonts/error text need extra height.
 * There is no unbounded nested LazyColumn and no eager composition of tracks. */
@Composable
internal fun UI9ModalListViewport(
    listTag: String,
    header: @Composable () -> Unit,
    footer: (@Composable () -> Unit)? = null,
    content: LazyListScope.() -> Unit,
) {
    val listState = rememberLazyListState()
    val footerState = rememberScrollState()
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val geometry = ui9ModalListGeometry(maxWidth.value, maxHeight.value, footer != null)
        val bound = geometry.viewportHeightDp.dp
        val horizontal = geometry.horizontalPaddingDp.dp
        val vertical = geometry.verticalPaddingDp.dp
        val footerLimit = geometry.footerHeightLimitDp
        val listModifier = Modifier.fillMaxWidth().testTag(listTag)
        Column(Modifier.fillMaxWidth().heightIn(max = bound)) {
            LazyColumn(
                modifier = if (footerLimit != null) listModifier.weight(1f, fill = false)
                    else listModifier.heightIn(max = bound),
                state = listState,
                contentPadding = PaddingValues(horizontal = horizontal, vertical = vertical),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                item(key = "ui9_modal_header") { header() }
                content()
                if (footer != null && footerLimit == null) {
                    item(key = "ui9_modal_footer") { footer() }
                }
            }
            if (footer != null && footerLimit != null) {
                Column(Modifier.fillMaxWidth().heightIn(max = footerLimit.dp)
                    .testTag("${listTag}_footer").verticalScroll(footerState)
                    .padding(horizontal = horizontal, vertical = vertical)) {
                    footer()
                }
            }
        }
    }
}
