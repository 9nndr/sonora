package com.anir.sonora.designsystem

import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember

/**
 * Pull-down refresh for a list that already scrolls. A drag that the list cannot consume at its
 * top edge is accumulated; past the threshold the refresh fires once and the accumulator resets.
 */
@Composable
fun Modifier.pullDownToRefresh(threshold: Dp = 72.dp, onTrigger: () -> Unit): Modifier {
    val limit = with(LocalDensity.current) { threshold.toPx() }
    val connection = remember(limit, onTrigger) {
        object : NestedScrollConnection {
            private var pulled = 0f
            private var armed = true

            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (source != NestedScrollSource.UserInput) return Offset.Zero
                if (available.y > 0f) {
                    pulled += available.y
                    if (pulled > limit && armed) {
                        armed = false
                        pulled = 0f
                        onTrigger()
                    }
                } else {
                    pulled = 0f
                    armed = true
                }
                return Offset.Zero
            }
        }
    }
    return this.nestedScroll(connection)
}
