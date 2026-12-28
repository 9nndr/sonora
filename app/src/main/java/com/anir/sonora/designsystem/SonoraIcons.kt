package com.anir.sonora.designsystem

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/** Lightweight hand-authored vector icons avoiding the ~10 MB material-icons-extended artifact. */
object SonoraIcons {

    private fun icon(name: String, block: ImageVector.Builder.() -> Unit): ImageVector =
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply(block).build()

    val Play: ImageVector by lazy {
        icon("Play") {
            path(fill = SolidColor(Color.Black)) {
                moveTo(7f, 5f); lineTo(19f, 12f); lineTo(7f, 19f); close()
            }
        }
    }

    val Pause: ImageVector by lazy {
        icon("Pause") {
            path(fill = SolidColor(Color.Black)) {
                moveTo(6.5f, 5f); lineTo(10.5f, 5f); lineTo(10.5f, 19f); lineTo(6.5f, 19f); close()
                moveTo(13.5f, 5f); lineTo(17.5f, 5f); lineTo(17.5f, 19f); lineTo(13.5f, 19f); close()
            }
        }
    }

    val Next: ImageVector by lazy {
        icon("Next") {
            path(fill = SolidColor(Color.Black)) {
                moveTo(5f, 6f); lineTo(14.5f, 12f); lineTo(5f, 18f); close()
                moveTo(16.5f, 6f); lineTo(19f, 6f); lineTo(19f, 18f); lineTo(16.5f, 18f); close()
            }
        }
    }

    val Previous: ImageVector by lazy {
        icon("Previous") {
            path(fill = SolidColor(Color.Black)) {
                moveTo(5f, 6f); lineTo(7.5f, 6f); lineTo(7.5f, 18f); lineTo(5f, 18f); close()
                moveTo(19f, 6f); lineTo(9.5f, 12f); lineTo(19f, 18f); close()
            }
        }
    }

    val Shuffle: ImageVector by lazy {
        icon("Shuffle") {
            path(stroke = SolidColor(Color.Black), strokeLineWidth = 2f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
                moveTo(4f, 17f); lineTo(8f, 17f); lineTo(16f, 7f); lineTo(20f, 7f)
                moveTo(17.5f, 4.5f); lineTo(20f, 7f); lineTo(17.5f, 9.5f)
                moveTo(4f, 7f); lineTo(8f, 7f); lineTo(10.5f, 10f)
                moveTo(13.5f, 14f); lineTo(16f, 17f); lineTo(20f, 17f)
                moveTo(17.5f, 14.5f); lineTo(20f, 17f); lineTo(17.5f, 19.5f)
            }
        }
    }

    val Repeat: ImageVector by lazy {
        icon("Repeat") {
            path(stroke = SolidColor(Color.Black), strokeLineWidth = 2f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
                moveTo(4f, 11f); lineTo(4f, 8f); lineTo(19f, 8f)
                moveTo(16f, 5f); lineTo(19f, 8f); lineTo(16f, 11f)
                moveTo(20f, 13f); lineTo(20f, 16f); lineTo(5f, 16f)
                moveTo(8f, 13f); lineTo(5f, 16f); lineTo(8f, 19f)
            }
        }
    }

    val RepeatOne: ImageVector by lazy {
        icon("RepeatOne") {
            path(stroke = SolidColor(Color.Black), strokeLineWidth = 2f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
                moveTo(4f, 11f); lineTo(4f, 8f); lineTo(19f, 8f)
                moveTo(16f, 5f); lineTo(19f, 8f); lineTo(16f, 11f)
                moveTo(20f, 13f); lineTo(20f, 16f); lineTo(5f, 16f)
                moveTo(8f, 13f); lineTo(5f, 16f); lineTo(8f, 19f)
                moveTo(11f, 10.5f); lineTo(12.2f, 9.8f); lineTo(12.2f, 14.5f)
            }
        }
    }

    val Library: ImageVector by lazy {
        icon("Library") {
            path(stroke = SolidColor(Color.Black), strokeLineWidth = 2f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
                moveTo(5f, 5f); lineTo(5f, 19f)
                moveTo(10f, 5f); lineTo(10f, 19f)
                moveTo(15f, 6f); lineTo(19.5f, 18.5f)
            }
        }
    }

    val MusicNote: ImageVector by lazy {
        icon("MusicNote") {
            path(fill = SolidColor(Color.Black)) {
                moveTo(12f, 4f); lineTo(19f, 4f); lineTo(19f, 7.5f); lineTo(14f, 7.5f); lineTo(14f, 16.5f)
                arcToRelative(3.5f, 3.5f, 0f, true, true, -2f, -3.16f)
                close()
            }
        }
    }

    val Album: ImageVector by lazy {
        icon("Album") {
            path(stroke = SolidColor(Color.Black), strokeLineWidth = 2f) {
                moveTo(12f, 3f)
                arcToRelative(9f, 9f, 0f, true, true, -0.01f, 0f); close()
                moveTo(12f, 9.5f)
                arcToRelative(2.5f, 2.5f, 0f, true, true, -0.01f, 0f); close()
            }
        }
    }

    val Download: ImageVector by lazy {
        icon("Download") {
            path(stroke = SolidColor(Color.Black), strokeLineWidth = 2f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
                moveTo(12f, 4f); lineTo(12f, 15f)
                moveTo(7.5f, 10.5f); lineTo(12f, 15f); lineTo(16.5f, 10.5f)
                moveTo(5f, 19f); lineTo(19f, 19f)
            }
        }
    }

    val Radio: ImageVector by lazy {
        icon("Radio") {
            path(stroke = SolidColor(Color.Black), strokeLineWidth = 2f, strokeLineCap = StrokeCap.Round) {
                moveTo(12f, 12f); lineTo(12.01f, 12f)
                moveTo(8.5f, 8.5f); arcToRelative(5f, 5f, 0f, false, false, 0f, 7f)
                moveTo(15.5f, 8.5f); arcToRelative(5f, 5f, 0f, false, true, 0f, 7f)
                moveTo(5.5f, 5.5f); arcToRelative(9.2f, 9.2f, 0f, false, false, 0f, 13f)
                moveTo(18.5f, 5.5f); arcToRelative(9.2f, 9.2f, 0f, false, true, 0f, 13f)
            }
        }
    }

    val History: ImageVector by lazy {
        icon("History") {
            path(stroke = SolidColor(Color.Black), strokeLineWidth = 2f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
                moveTo(4f, 12f); arcToRelative(8f, 8f, 0f, true, true, 2.3f, 5.7f)
                moveTo(4f, 7f); lineTo(4f, 12f); lineTo(9f, 12f)
                moveTo(12f, 8f); lineTo(12f, 12.5f); lineTo(15f, 14f)
            }
        }
    }

    val Sort: ImageVector by lazy {
        icon("Sort") {
            path(stroke = SolidColor(Color.Black), strokeLineWidth = 2f, strokeLineCap = StrokeCap.Round) {
                moveTo(4f, 7f); lineTo(20f, 7f)
                moveTo(4f, 12f); lineTo(15f, 12f)
                moveTo(4f, 17f); lineTo(10f, 17f)
            }
        }
    }

    val Queue: ImageVector by lazy {
        icon("Queue") {
            path(stroke = SolidColor(Color.Black), strokeLineWidth = 2f, strokeLineCap = StrokeCap.Round) {
                moveTo(4f, 6f); lineTo(16f, 6f)
                moveTo(4f, 11f); lineTo(16f, 11f)
                moveTo(4f, 16f); lineTo(11f, 16f)
                moveTo(16f, 14f); lineTo(21f, 16.5f); lineTo(16f, 19f); close()
            }
        }
    }

    val Equalizer: ImageVector by lazy {
        icon("Equalizer") {
            path(stroke = SolidColor(Color.Black), strokeLineWidth = 2f, strokeLineCap = StrokeCap.Round) {
                moveTo(6f, 4f); lineTo(6f, 20f)
                moveTo(12f, 4f); lineTo(12f, 20f)
                moveTo(18f, 4f); lineTo(18f, 20f)
            }
            path(fill = SolidColor(Color.Black)) {
                moveTo(3.5f, 13f); lineTo(8.5f, 13f); lineTo(8.5f, 16f); lineTo(3.5f, 16f); close()
                moveTo(9.5f, 7f); lineTo(14.5f, 7f); lineTo(14.5f, 10f); lineTo(9.5f, 10f); close()
                moveTo(15.5f, 12f); lineTo(20.5f, 12f); lineTo(20.5f, 15f); lineTo(15.5f, 15f); close()
            }
        }
    }

    val Timer: ImageVector by lazy {
        icon("Timer") {
            path(stroke = SolidColor(Color.Black), strokeLineWidth = 2f, strokeLineCap = StrokeCap.Round) {
                moveTo(9f, 3f); lineTo(15f, 3f)
                moveTo(12f, 13f); lineTo(15.5f, 9.5f)
                moveTo(12f, 6f); arcToRelative(7.5f, 7.5f, 0f, true, true, -0.01f, 0f); close()
            }
        }
    }
}
