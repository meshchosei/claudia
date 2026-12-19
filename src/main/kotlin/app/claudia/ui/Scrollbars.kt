package app.claudia.ui

import androidx.compose.foundation.v2.ScrollbarAdapter
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/** Senkrechte Leiste im gemeinsamen Stil; nur wenn es etwas zu scrollen gibt ([shown]). */
@Composable
fun VisibleVerticalScrollbar(adapter: ScrollbarAdapter, shown: Boolean, desc: String, modifier: Modifier = Modifier) {
    if (!shown) return
    Box(modifier.width(SCROLLBAR_WIDTH).fillMaxHeight()) {
        VerticalScrollbar(adapter, Modifier.fillMaxHeight().semantics { contentDescription = desc }, style = bauhausScrollbarStyle())
    }
}
