package com.masfana.fanacumik.app

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

internal object AppIcons {
    private val strokeBrush = SolidColor(Color.Black)

    val ArrowBack: ImageVector by lazy {
        icon("ArrowBack") {
            moveTo(15f, 5f)
            lineTo(8f, 12f)
            lineTo(15f, 19f)
        }
    }

    val ChevronRight: ImageVector by lazy {
        icon("ChevronRight") {
            moveTo(9f, 5f)
            lineTo(16f, 12f)
            lineTo(9f, 19f)
        }
    }

    val Search: ImageVector by lazy {
        icon("Search") {
            // Circle centered at (10.5, 10.5), radius 6.5
            moveTo(17f, 10.5f)
            arcTo(6.5f, 6.5f, 0f, isMoreThanHalf = true, isPositiveArc = true, 4f, 10.5f)
            arcTo(6.5f, 6.5f, 0f, isMoreThanHalf = true, isPositiveArc = true, 17f, 10.5f)
            moveTo(15.2f, 15.2f)
            lineTo(20f, 20f)
        }
    }

    val Close: ImageVector by lazy {
        icon("Close") {
            moveTo(6f, 6f)
            lineTo(18f, 18f)
            moveTo(18f, 6f)
            lineTo(6f, 18f)
        }
    }

    val Refresh: ImageVector by lazy {
        icon("Refresh") {
            moveTo(20f, 12f)
            arcTo(8f, 8f, 0f, isMoreThanHalf = true, isPositiveArc = true, 17.6f, 6.4f)
            moveTo(20f, 4f)
            lineTo(20f, 8.5f)
            lineTo(15.5f, 8.5f)
        }
    }

    val History: ImageVector by lazy {
        icon("History") {
            moveTo(6.34f, 17.66f)
            arcTo(8f, 8f, 0f, isMoreThanHalf = true, isPositiveArc = false, 4.48f, 9.26f)
            moveTo(4.3f, 5.7f)
            lineTo(4.48f, 9.26f)
            lineTo(7.8f, 8.3f)
            moveTo(12f, 8f)
            lineTo(12f, 12f)
            lineTo(15f, 14f)
        }
    }

    val Settings: ImageVector by lazy {
        icon("Settings") {
            // Sliders icon (clean horizontal equalizer controls)
            moveTo(4f, 7f)
            lineTo(20f, 7f)
            moveTo(4f, 12f)
            lineTo(20f, 12f)
            moveTo(4f, 17f)
            lineTo(20f, 17f)
            moveTo(9f, 5f)
            lineTo(9f, 9f)
            moveTo(15f, 10f)
            lineTo(15f, 14f)
            moveTo(10f, 15f)
            lineTo(10f, 19f)
        }
    }

    val ChaptersList: ImageVector by lazy {
        icon("ChaptersList") {
            moveTo(5f, 7f)
            lineTo(19f, 7f)
            moveTo(5f, 12f)
            lineTo(19f, 12f)
            moveTo(5f, 17f)
            lineTo(14f, 17f)
        }
    }

    val SkipPrevious: ImageVector by lazy {
        icon("SkipPrevious") {
            moveTo(6f, 6f)
            lineTo(6f, 18f)
            moveTo(18f, 6f)
            lineTo(10f, 12f)
            lineTo(18f, 18f)
            close()
        }
    }

    val SkipNext: ImageVector by lazy {
        icon("SkipNext") {
            moveTo(18f, 6f)
            lineTo(18f, 18f)
            moveTo(6f, 6f)
            lineTo(14f, 12f)
            lineTo(6f, 18f)
            close()
        }
    }

    val Play: ImageVector by lazy {
        icon("Play") {
            moveTo(7f, 5f)
            lineTo(19f, 12f)
            lineTo(7f, 19f)
            close()
        }
    }

    val Pause: ImageVector by lazy {
        icon("Pause") {
            moveTo(8f, 5f)
            lineTo(8f, 19f)
            moveTo(16f, 5f)
            lineTo(16f, 19f)
        }
    }

    val Zoom: ImageVector by lazy {
        icon("Zoom") {
            moveTo(16.5f, 10.5f)
            arcTo(6f, 6f, 0f, isMoreThanHalf = true, isPositiveArc = true, 4.5f, 10.5f)
            arcTo(6f, 6f, 0f, isMoreThanHalf = true, isPositiveArc = true, 16.5f, 10.5f)
            moveTo(15f, 15f)
            lineTo(20f, 20f)
            moveTo(8f, 10.5f)
            lineTo(13f, 10.5f)
            moveTo(10.5f, 8f)
            lineTo(10.5f, 13f)
        }
    }

    val ScrollMode: ImageVector by lazy {
        icon("ScrollMode") {
            moveTo(12f, 4f)
            lineTo(12f, 20f)
            moveTo(8.5f, 7.5f)
            lineTo(12f, 4f)
            lineTo(15.5f, 7.5f)
            moveTo(8.5f, 16.5f)
            lineTo(12f, 20f)
            lineTo(15.5f, 16.5f)
        }
    }

    val PagedMode: ImageVector by lazy {
        icon("PagedMode") {
            moveTo(4f, 6f)
            lineTo(12f, 7.5f)
            lineTo(20f, 6f)
            lineTo(20f, 18f)
            lineTo(12f, 19.5f)
            lineTo(4f, 18f)
            close()
            moveTo(12f, 7.5f)
            lineTo(12f, 19.5f)
        }
    }

    val Fullscreen: ImageVector by lazy {
        icon("Fullscreen") {
            moveTo(4f, 9f)
            lineTo(4f, 4f)
            lineTo(9f, 4f)
            moveTo(15f, 4f)
            lineTo(20f, 4f)
            lineTo(20f, 9f)
            moveTo(20f, 15f)
            lineTo(20f, 20f)
            lineTo(15f, 20f)
            moveTo(9f, 20f)
            lineTo(4f, 20f)
            lineTo(4f, 15f)
        }
    }

    val FullscreenExit: ImageVector by lazy {
        icon("FullscreenExit") {
            moveTo(9f, 4f)
            lineTo(9f, 9f)
            lineTo(4f, 9f)
            moveTo(15f, 4f)
            lineTo(15f, 9f)
            lineTo(20f, 9f)
            moveTo(15f, 20f)
            lineTo(15f, 15f)
            lineTo(20f, 15f)
            moveTo(9f, 20f)
            lineTo(9f, 15f)
            lineTo(4f, 15f)
        }
    }

    val Delete: ImageVector by lazy {
        icon("Delete") {
            moveTo(3f, 6f)
            lineTo(21f, 6f)
            moveTo(8f, 6f)
            lineTo(8f, 4f)
            lineTo(16f, 4f)
            lineTo(16f, 6f)
            moveTo(5f, 6f)
            lineTo(6f, 20f)
            lineTo(18f, 20f)
            lineTo(19f, 6f)
            moveTo(10f, 11f)
            lineTo(10f, 16f)
            moveTo(14f, 11f)
            lineTo(14f, 16f)
        }
    }

    val Download: ImageVector by lazy {
        icon("Download") {
            moveTo(12f, 4f)
            lineTo(12f, 15f)
            moveTo(7.5f, 10.5f)
            lineTo(12f, 15f)
            lineTo(16.5f, 10.5f)
            moveTo(4f, 16f)
            lineTo(4f, 19f)
            lineTo(20f, 19f)
            lineTo(20f, 16f)
        }
    }

    val CheckCircle: ImageVector by lazy {
        icon("CheckCircle") {
            moveTo(21f, 12f)
            arcTo(9f, 9f, 0f, isMoreThanHalf = true, isPositiveArc = true, 3f, 12f)
            arcTo(9f, 9f, 0f, isMoreThanHalf = true, isPositiveArc = true, 21f, 12f)
            moveTo(8.5f, 12.2f)
            lineTo(11f, 14.7f)
            lineTo(15.8f, 9.5f)
        }
    }

    val MarkUnread: ImageVector by lazy {
        icon("MarkUnread") {
            moveTo(21f, 12f)
            arcTo(9f, 9f, 0f, isMoreThanHalf = true, isPositiveArc = true, 3f, 12f)
            arcTo(9f, 9f, 0f, isMoreThanHalf = true, isPositiveArc = true, 21f, 12f)
            moveTo(8f, 12f)
            lineTo(16f, 12f)
        }
    }

    val MoreVert: ImageVector by lazy {
        icon("MoreVert") {
            moveTo(12f, 5.5f)
            lineTo(12f, 6.5f)
            moveTo(12f, 11.5f)
            lineTo(12f, 12.5f)
            moveTo(12f, 17.5f)
            lineTo(12f, 18.5f)
        }
    }

    val Storage: ImageVector by lazy {
        icon("Storage") {
            moveTo(4f, 6f)
            lineTo(20f, 6f)
            lineTo(20f, 10.5f)
            lineTo(4f, 10.5f)
            close()
            moveTo(4f, 13.5f)
            lineTo(20f, 13.5f)
            lineTo(20f, 18f)
            lineTo(4f, 18f)
            close()
            moveTo(7.5f, 8.25f)
            lineTo(8.5f, 8.25f)
            moveTo(7.5f, 15.75f)
            lineTo(8.5f, 15.75f)
        }
    }

    val ExpandMore: ImageVector by lazy {
        icon("ExpandMore") {
            moveTo(6f, 9f)
            lineTo(12f, 15f)
            lineTo(18f, 9f)
        }
    }

    val ExpandLess: ImageVector by lazy {
        icon("ExpandLess") {
            moveTo(6f, 15f)
            lineTo(12f, 9f)
            lineTo(18f, 15f)
        }
    }

    private inline fun icon(
        name: String,
        block: androidx.compose.ui.graphics.vector.PathBuilder.() -> Unit,
    ): ImageVector = ImageVector.Builder(
        name = name,
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(
            fill = null,
            stroke = strokeBrush,
            strokeLineWidth = 1.9f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
            pathBuilder = block,
        )
    }.build()
}
