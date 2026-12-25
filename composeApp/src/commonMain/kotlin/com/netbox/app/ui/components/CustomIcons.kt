package com.netbox.app.ui.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

object NetBoxIcons {
    val Fullscreen: ImageVector by lazy {
        ImageVector.Builder(
            name = "Fullscreen",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                // Top-right diagonal arrow ↗
                moveTo(14.5f, 4.5f)
                lineTo(19.5f, 4.5f)
                lineTo(19.5f, 9.5f)
                moveTo(19.5f, 4.5f)
                lineTo(13.5f, 10.5f)
                // Bottom-left diagonal arrow ↙
                moveTo(9.5f, 19.5f)
                lineTo(4.5f, 19.5f)
                lineTo(4.5f, 14.5f)
                moveTo(4.5f, 19.5f)
                lineTo(10.5f, 13.5f)
            }
        }.build()
    }

    val AiSparkle: ImageVector by lazy {
        ImageVector.Builder(
            name = "AiSparkle",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                // Outline 4-point AI star
                moveTo(10.5f, 4.0f)
                curveTo(10.9f, 8.2f, 12.8f, 10.1f, 17.0f, 10.5f)
                curveTo(12.8f, 10.9f, 10.9f, 12.8f, 10.5f, 17.0f)
                curveTo(10.1f, 12.8f, 8.2f, 10.9f, 4.0f, 10.5f)
                curveTo(8.2f, 10.1f, 10.1f, 8.2f, 10.5f, 4.0f)
                close()
                // Small secondary outline sparkle (top-right)
                moveTo(18.5f, 15.0f)
                lineTo(18.5f, 20.0f)
                moveTo(16.0f, 17.5f)
                lineTo(21.0f, 17.5f)
            }
        }.build()
    }

    val ChatHistory: ImageVector by lazy {
        ImageVector.Builder(
            name = "ChatHistory",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                // Rounded speech bubble with bottom-left tail
                moveTo(7.0f, 4.5f)
                lineTo(17.0f, 4.5f)
                curveTo(18.66f, 4.5f, 20.0f, 5.84f, 20.0f, 7.5f)
                lineTo(20.0f, 14.0f)
                curveTo(20.0f, 15.66f, 18.66f, 17.0f, 17.0f, 17.0f)
                lineTo(9.5f, 17.0f)
                lineTo(5.0f, 20.0f)
                lineTo(5.0f, 16.3f)
                curveTo(4.38f, 15.72f, 4.0f, 14.9f, 4.0f, 14.0f)
                lineTo(4.0f, 7.5f)
                curveTo(4.0f, 5.84f, 5.34f, 4.5f, 7.0f, 4.5f)
                close()
                // Two subtle chat lines
                moveTo(8.2f, 9.2f)
                lineTo(15.8f, 9.2f)
                moveTo(8.2f, 12.6f)
                lineTo(13.2f, 12.6f)
            }
        }.build()
    }

    val NewChat: ImageVector by lazy {
        ImageVector.Builder(
            name = "NewChat",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                // Rounded square frame matching outline style
                moveTo(7.5f, 4.5f)
                lineTo(16.5f, 4.5f)
                curveTo(18.16f, 4.5f, 19.5f, 5.84f, 19.5f, 7.5f)
                lineTo(19.5f, 16.5f)
                curveTo(19.5f, 18.16f, 18.16f, 19.5f, 16.5f, 19.5f)
                lineTo(7.5f, 19.5f)
                curveTo(5.84f, 19.5f, 4.5f, 18.16f, 4.5f, 16.5f)
                lineTo(4.5f, 7.5f)
                curveTo(4.5f, 5.84f, 5.84f, 4.5f, 7.5f, 4.5f)
                close()
                // Centered plus sign
                moveTo(12.0f, 8.8f)
                lineTo(12.0f, 15.2f)
                moveTo(8.8f, 12.0f)
                lineTo(15.2f, 12.0f)
            }
        }.build()
    }

    val Save: ImageVector by lazy {
        ImageVector.Builder(
            name = "Save",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                // Outer floppy body with beveled top-right corner
                moveTo(6.0f, 4.0f)
                lineTo(16.2f, 4.0f)
                lineTo(20.0f, 7.8f)
                lineTo(20.0f, 18.0f)
                curveTo(20.0f, 19.1f, 19.1f, 20.0f, 18.0f, 20.0f)
                lineTo(6.0f, 20.0f)
                curveTo(4.9f, 20.0f, 4.0f, 19.1f, 4.0f, 18.0f)
                lineTo(4.0f, 6.0f)
                curveTo(4.0f, 4.9f, 4.9f, 4.0f, 6.0f, 4.0f)
                close()
                // Top label slot
                moveTo(8.0f, 4.0f)
                lineTo(8.0f, 8.5f)
                lineTo(15.0f, 8.5f)
                lineTo(15.0f, 4.0f)
                // Bottom diskette pocket
                moveTo(7.5f, 20.0f)
                lineTo(7.5f, 13.5f)
                lineTo(16.5f, 13.5f)
                lineTo(16.5f, 20.0f)
            }
        }.build()
    }

    val MihomoGlobe: ImageVector by lazy {
        ImageVector.Builder(
            name = "MihomoGlobe",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                // Outer circle
                moveTo(12f, 3.5f)
                curveTo(16.69f, 3.5f, 20.5f, 7.31f, 20.5f, 12f)
                curveTo(20.5f, 16.69f, 16.69f, 20.5f, 12f, 20.5f)
                curveTo(7.31f, 20.5f, 3.5f, 16.69f, 3.5f, 12f)
                curveTo(3.5f, 7.31f, 7.31f, 3.5f, 12f, 3.5f)
                close()
                // Meridian oval
                moveTo(12f, 3.5f)
                curveTo(14.5f, 6.2f, 15.6f, 9.0f, 15.6f, 12f)
                curveTo(15.6f, 15.0f, 14.5f, 17.8f, 12f, 20.5f)
                curveTo(9.5f, 17.8f, 8.4f, 15.0f, 8.4f, 12f)
                curveTo(8.4f, 9.0f, 9.5f, 6.2f, 12f, 3.5f)
                close()
                // Equator & latitude lines
                moveTo(3.8f, 12f)
                lineTo(20.2f, 12f)
                moveTo(5.2f, 8.0f)
                lineTo(18.8f, 8.0f)
                moveTo(5.2f, 16.0f)
                lineTo(18.8f, 16.0f)
            }
        }.build()
    }

    val EasyTierMesh: ImageVector by lazy {
        ImageVector.Builder(
            name = "EasyTierMesh",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                // Mesh edges
                moveTo(10.3f, 8.0f)
                lineTo(7.4f, 14.8f)
                moveTo(13.7f, 8.0f)
                lineTo(16.6f, 14.8f)
                moveTo(8.8f, 17.0f)
                lineTo(15.2f, 17.0f)
                // Top node circle
                moveTo(12f, 3.8f)
                curveTo(13.38f, 3.8f, 14.5f, 4.92f, 14.5f, 6.3f)
                curveTo(14.5f, 7.68f, 13.38f, 8.8f, 12f, 8.8f)
                curveTo(10.62f, 8.8f, 9.5f, 7.68f, 9.5f, 6.3f)
                curveTo(9.5f, 4.92f, 10.62f, 3.8f, 12f, 3.8f)
                close()
                // Bottom-left node circle
                moveTo(6.3f, 14.5f)
                curveTo(7.68f, 14.5f, 8.8f, 15.62f, 8.8f, 17.0f)
                curveTo(8.8f, 18.38f, 7.68f, 19.5f, 6.3f, 19.5f)
                curveTo(4.92f, 19.5f, 3.8f, 18.38f, 3.8f, 17.0f)
                curveTo(3.8f, 15.62f, 4.92f, 14.5f, 6.3f, 14.5f)
                close()
                // Bottom-right node circle
                moveTo(17.7f, 14.5f)
                curveTo(19.08f, 14.5f, 20.2f, 15.62f, 20.2f, 17.0f)
                curveTo(20.2f, 18.38f, 19.08f, 19.5f, 17.7f, 19.5f)
                curveTo(16.32f, 19.5f, 15.2f, 18.38f, 15.2f, 17.0f)
                curveTo(15.2f, 15.62f, 16.32f, 14.5f, 17.7f, 14.5f)
                close()
            }
        }.build()
    }



    val RuntimeConfig: ImageVector by lazy {
        ImageVector.Builder(
            name = "RuntimeConfig",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                // Rounded document with folded top-right corner
                moveTo(7.0f, 3.8f)
                lineTo(14.5f, 3.8f)
                lineTo(18.8f, 8.1f)
                lineTo(18.8f, 18.2f)
                curveTo(18.8f, 19.3f, 17.9f, 20.2f, 16.8f, 20.2f)
                lineTo(7.0f, 20.2f)
                curveTo(5.9f, 20.2f, 5.0f, 19.3f, 5.0f, 18.2f)
                lineTo(5.0f, 5.8f)
                curveTo(5.0f, 4.7f, 5.9f, 3.8f, 7.0f, 3.8f)
                close()
                // Corner fold
                moveTo(14.2f, 3.8f)
                lineTo(14.2f, 8.3f)
                lineTo(18.8f, 8.3f)
                // Config text lines
                moveTo(8.5f, 12.3f)
                lineTo(15.3f, 12.3f)
                moveTo(8.5f, 15.8f)
                lineTo(13.2f, 15.8f)
            }
        }.build()
    }

    val Copy: ImageVector by lazy {
        ImageVector.Builder(
            name = "Copy",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                // Front rounded rect
                moveTo(10.5f, 9.0f)
                lineTo(17.5f, 9.0f)
                curveTo(18.6f, 9.0f, 19.5f, 9.9f, 19.5f, 11.0f)
                lineTo(19.5f, 18.0f)
                curveTo(19.5f, 19.1f, 18.6f, 20.0f, 17.5f, 20.0f)
                lineTo(10.5f, 20.0f)
                curveTo(9.4f, 20.0f, 8.5f, 19.1f, 8.5f, 18.0f)
                lineTo(8.5f, 11.0f)
                curveTo(8.5f, 9.9f, 9.4f, 9.0f, 10.5f, 9.0f)
                close()
                // Back rounded rect corner
                moveTo(15.5f, 9.0f)
                lineTo(15.5f, 6.0f)
                curveTo(15.5f, 4.9f, 14.6f, 4.0f, 13.5f, 4.0f)
                lineTo(6.5f, 4.0f)
                curveTo(5.4f, 4.0f, 4.5f, 4.9f, 4.5f, 6.0f)
                lineTo(4.5f, 13.0f)
                curveTo(4.5f, 14.1f, 5.4f, 15.0f, 6.5f, 15.0f)
                lineTo(8.5f, 15.0f)
            }
        }.build()
    }

    val ArrowDown: ImageVector by lazy {
        ImageVector.Builder(
            name = "ArrowDown",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(12f, 5f)
                lineTo(12f, 19f)
                moveTo(6f, 13f)
                lineTo(12f, 19f)
                lineTo(18f, 13f)
            }
        }.build()
    }

    val Plus: ImageVector by lazy {
        ImageVector.Builder(
            name = "Plus",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(12f, 5f)
                lineTo(12f, 19f)
                moveTo(5f, 12f)
                lineTo(19f, 12f)
            }
        }.build()
    }

    val ExternalLink: ImageVector by lazy {
        ImageVector.Builder(
            name = "ExternalLink",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                // Open rounded square on bottom-left
                moveTo(14f, 4.5f)
                lineTo(20f, 4.5f)
                lineTo(20f, 10.5f)
                moveTo(20f, 4.5f)
                lineTo(11.5f, 13f)
                moveTo(18f, 13.5f)
                lineTo(18f, 17.5f)
                curveTo(18f, 18.88f, 16.88f, 20f, 15.5f, 20f)
                lineTo(6.5f, 20f)
                curveTo(5.12f, 20f, 4f, 18.88f, 4f, 17.5f)
                lineTo(4f, 8.5f)
                curveTo(4f, 7.12f, 5.12f, 6f, 6.5f, 6f)
                lineTo(10.5f, 6f)
            }
        }.build()
    }
}
