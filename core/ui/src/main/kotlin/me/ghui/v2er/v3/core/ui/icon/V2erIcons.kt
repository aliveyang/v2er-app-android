package me.ghui.v2er.v3.core.ui.icon

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/**
 * 精简版 Material 24dp 矢量图标集，仅收录原 `material-icons-extended` 中实际用到的图标，
 * 避免全量引入 >20MB 的扩展图标库拖累编译速度与安装包体积。
 */
object V2erIcons {

    private fun icon(
        name: String,
        autoMirror: Boolean = false,
        block: PathBuilder.() -> Unit,
    ): ImageVector = ImageVector.Builder(
        name = name,
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
        autoMirror = autoMirror,
    ).path(
        fill = SolidColor(Color.Black),
        fillAlpha = 1f,
        stroke = null,
        strokeAlpha = 1f,
        strokeLineWidth = 1f,
        strokeLineCap = StrokeCap.Butt,
        strokeLineJoin = StrokeJoin.Bevel,
        strokeLineMiter = 1f,
        pathFillType = PathFillType.NonZero,
        pathBuilder = block,
    ).build()

    val Bookmark: ImageVector by lazy {
        icon("Bookmark") {
            moveTo(17f, 3f)
            horizontalLineTo(7f)
            curveToRelative(-1.1f, 0f, -2f, 0.9f, -2f, 2f)
            verticalLineToRelative(16f)
            lineToRelative(7f, -3f)
            lineToRelative(7f, 3f)
            verticalLineTo(5f)
            curveToRelative(0f, -1.1f, -0.9f, -2f, -2f, -2f)
            close()
        }
    }

    val BookmarkBorder: ImageVector by lazy {
        icon("BookmarkBorder") {
            moveTo(17f, 3f)
            horizontalLineTo(7f)
            curveToRelative(-1.1f, 0f, -2f, 0.9f, -2f, 2f)
            verticalLineToRelative(16f)
            lineToRelative(7f, -3f)
            lineToRelative(7f, 3f)
            verticalLineTo(5f)
            curveToRelative(0f, -1.1f, -0.9f, -2f, -2f, -2f)
            close()
            moveTo(17f, 18f)
            lineToRelative(-5f, -2.18f)
            lineTo(7f, 18f)
            verticalLineTo(5f)
            horizontalLineToRelative(10f)
            verticalLineToRelative(13f)
            close()
        }
    }

    val DarkMode: ImageVector by lazy {
        icon("DarkMode") {
            moveTo(9.37f, 5.51f)
            curveTo(9.19f, 6.15f, 9.1f, 6.82f, 9.1f, 7.5f)
            curveToRelative(0f, 4.08f, 3.32f, 7.4f, 7.4f, 7.4f)
            curveToRelative(0.68f, 0f, 1.35f, -0.09f, 1.99f, -0.27f)
            curveTo(17.45f, 17.19f, 14.93f, 19f, 12f, 19f)
            curveToRelative(-3.86f, 0f, -7f, -3.14f, -7f, -7f)
            curveTo(5f, 9.07f, 6.81f, 6.55f, 9.37f, 5.51f)
            close()
            moveTo(12f, 3f)
            curveToRelative(-4.97f, 0f, -9f, 4.03f, -9f, 9f)
            reflectiveCurveToRelative(4.03f, 9f, 9f, 9f)
            reflectiveCurveToRelative(9f, -4.03f, 9f, -9f)
            curveToRelative(0f, -0.46f, -0.04f, -0.92f, -0.1f, -1.36f)
            curveToRelative(-0.98f, 1.37f, -2.58f, 2.26f, -4.4f, 2.26f)
            curveToRelative(-2.98f, 0f, -5.4f, -2.42f, -5.4f, -5.4f)
            curveToRelative(0f, -1.81f, 0.89f, -3.42f, 2.26f, -4.4f)
            curveTo(12.92f, 3.04f, 12.46f, 3f, 12f, 3f)
            close()
        }
    }

    val LightMode: ImageVector by lazy {
        icon("LightMode") {
            moveTo(12f, 7f)
            curveToRelative(-2.76f, 0f, -5f, 2.24f, -5f, 5f)
            reflectiveCurveToRelative(2.24f, 5f, 5f, 5f)
            reflectiveCurveToRelative(5f, -2.24f, 5f, -5f)
            reflectiveCurveTo(14.76f, 7f, 12f, 7f)
            close()
            moveTo(12f, 15f)
            curveToRelative(-1.65f, 0f, -3f, -1.35f, -3f, -3f)
            reflectiveCurveToRelative(1.35f, -3f, 3f, -3f)
            reflectiveCurveToRelative(3f, 1.35f, 3f, 3f)
            reflectiveCurveTo(13.65f, 15f, 12f, 15f)
            close()
            moveTo(11f, 1f)
            horizontalLineToRelative(2f)
            verticalLineToRelative(3f)
            horizontalLineToRelative(-2f)
            close()
            moveTo(11f, 20f)
            horizontalLineToRelative(2f)
            verticalLineToRelative(3f)
            horizontalLineToRelative(-2f)
            close()
            moveTo(3.55f, 4.96f)
            lineToRelative(1.41f, -1.41f)
            lineToRelative(1.79f, 1.8f)
            lineToRelative(-1.41f, 1.41f)
            close()
            moveTo(17.24f, 18.66f)
            lineToRelative(1.41f, -1.41f)
            lineToRelative(1.8f, 1.79f)
            lineToRelative(-1.41f, 1.41f)
            close()
            moveTo(20f, 11f)
            horizontalLineToRelative(3f)
            verticalLineToRelative(2f)
            horizontalLineToRelative(-3f)
            close()
            moveTo(1f, 11f)
            horizontalLineToRelative(3f)
            verticalLineToRelative(2f)
            horizontalLineTo(1f)
            close()
            moveTo(3.55f, 19.04f)
            lineToRelative(1.79f, -1.8f)
            lineToRelative(1.41f, 1.41f)
            lineToRelative(-1.79f, 1.8f)
            close()
            moveTo(17.24f, 5.34f)
            lineToRelative(1.8f, -1.79f)
            lineToRelative(1.41f, 1.41f)
            lineToRelative(-1.8f, 1.79f)
            close()
        }
    }

    val Download: ImageVector by lazy {
        icon("Download") {
            moveTo(19f, 9f)
            horizontalLineToRelative(-4f)
            verticalLineTo(3f)
            horizontalLineTo(9f)
            verticalLineToRelative(6f)
            horizontalLineTo(5f)
            lineToRelative(7f, 7f)
            lineToRelative(7f, -7f)
            close()
            moveTo(11f, 11f)
            verticalLineTo(5f)
            horizontalLineToRelative(2f)
            verticalLineToRelative(6f)
            horizontalLineToRelative(1.17f)
            lineTo(12f, 13.17f)
            lineTo(9.83f, 11f)
            horizontalLineTo(11f)
            close()
            moveTo(5f, 18f)
            horizontalLineToRelative(14f)
            verticalLineToRelative(2f)
            horizontalLineTo(5f)
            close()
        }
    }

    val ErrorOutline: ImageVector by lazy {
        icon("ErrorOutline") {
            moveTo(11f, 15f)
            horizontalLineToRelative(2f)
            verticalLineToRelative(2f)
            horizontalLineToRelative(-2f)
            close()
            moveTo(11f, 7f)
            horizontalLineToRelative(2f)
            verticalLineToRelative(6f)
            horizontalLineToRelative(-2f)
            close()
            moveTo(11.99f, 2f)
            curveTo(6.47f, 2f, 2f, 6.48f, 2f, 12f)
            reflectiveCurveToRelative(4.47f, 10f, 9.99f, 10f)
            curveTo(17.52f, 22f, 22f, 17.52f, 22f, 12f)
            reflectiveCurveTo(17.52f, 2f, 11.99f, 2f)
            close()
            moveTo(12f, 20f)
            curveToRelative(-4.42f, 0f, -8f, -3.58f, -8f, -8f)
            reflectiveCurveToRelative(3.58f, -8f, 8f, -8f)
            reflectiveCurveToRelative(8f, 3.58f, 8f, 8f)
            reflectiveCurveToRelative(-3.58f, 8f, -8f, 8f)
            close()
        }
    }

    val ExploreOutlined: ImageVector by lazy {
        icon("ExploreOutlined") {
            moveTo(12f, 2f)
            curveTo(6.48f, 2f, 2f, 6.48f, 2f, 12f)
            reflectiveCurveToRelative(4.48f, 10f, 10f, 10f)
            reflectiveCurveToRelative(10f, -4.48f, 10f, -10f)
            reflectiveCurveTo(17.52f, 2f, 12f, 2f)
            close()
            moveTo(12f, 20f)
            curveToRelative(-4.41f, 0f, -8f, -3.59f, -8f, -8f)
            reflectiveCurveToRelative(3.59f, -8f, 8f, -8f)
            reflectiveCurveToRelative(8f, 3.59f, 8f, 8f)
            reflectiveCurveToRelative(-3.59f, 8f, -8f, 8f)
            close()
            moveTo(6.5f, 17.5f)
            lineToRelative(7.51f, -3.49f)
            lineTo(17.5f, 6.5f)
            lineTo(9.99f, 9.99f)
            lineTo(6.5f, 17.5f)
            close()
            moveTo(12f, 10.9f)
            curveToRelative(0.61f, 0f, 1.1f, 0.49f, 1.1f, 1.1f)
            reflectiveCurveToRelative(-0.49f, 1.1f, -1.1f, 1.1f)
            reflectiveCurveToRelative(-1.1f, -0.49f, -1.1f, -1.1f)
            reflectiveCurveToRelative(0.49f, -1.1f, 1.1f, -1.1f)
            close()
        }
    }

    val ExploreFilled: ImageVector by lazy {
        icon("ExploreFilled") {
            moveTo(12f, 10.9f)
            curveToRelative(-0.61f, 0f, -1.1f, 0.49f, -1.1f, 1.1f)
            reflectiveCurveToRelative(0.49f, 1.1f, 1.1f, 1.1f)
            reflectiveCurveToRelative(1.1f, -0.49f, 1.1f, -1.1f)
            reflectiveCurveToRelative(-0.49f, -1.1f, -1.1f, -1.1f)
            close()
            moveTo(12f, 2f)
            curveTo(6.48f, 2f, 2f, 6.48f, 2f, 12f)
            reflectiveCurveToRelative(4.48f, 10f, 10f, 10f)
            reflectiveCurveToRelative(10f, -4.48f, 10f, -10f)
            reflectiveCurveTo(17.52f, 2f, 12f, 2f)
            close()
            moveTo(14.19f, 14.19f)
            lineTo(6f, 18f)
            lineToRelative(3.81f, -8.19f)
            lineTo(18f, 6f)
            lineToRelative(-3.81f, 8.19f)
            close()
        }
    }

    val HelpOutline: ImageVector by lazy {
        icon("HelpOutline", autoMirror = true) {
            moveTo(11f, 18f)
            horizontalLineToRelative(2f)
            verticalLineToRelative(-2f)
            horizontalLineToRelative(-2f)
            verticalLineToRelative(2f)
            close()
            moveTo(12f, 2f)
            curveTo(6.48f, 2f, 2f, 6.48f, 2f, 12f)
            reflectiveCurveToRelative(4.48f, 10f, 10f, 10f)
            reflectiveCurveToRelative(10f, -4.48f, 10f, -10f)
            reflectiveCurveTo(17.52f, 2f, 12f, 2f)
            close()
            moveTo(12f, 20f)
            curveToRelative(-4.41f, 0f, -8f, -3.59f, -8f, -8f)
            reflectiveCurveToRelative(3.59f, -8f, 8f, -8f)
            reflectiveCurveToRelative(8f, 3.59f, 8f, 8f)
            reflectiveCurveToRelative(-3.59f, 8f, -8f, 8f)
            close()
            moveTo(12f, 6f)
            curveToRelative(-2.21f, 0f, -4f, 1.79f, -4f, 4f)
            horizontalLineToRelative(2f)
            curveToRelative(0f, -1.1f, 0.9f, -2f, 2f, -2f)
            reflectiveCurveToRelative(2f, 0.9f, 2f, 2f)
            curveToRelative(0f, 2f, -3f, 1.75f, -3f, 5f)
            horizontalLineToRelative(2f)
            curveToRelative(0f, -2.25f, 3f, -2.5f, 3f, -5f)
            curveToRelative(0f, -2.21f, -1.79f, -4f, -4f, -4f)
            close()
        }
    }

    val Inbox: ImageVector by lazy {
        icon("Inbox") {
            moveTo(19f, 3f)
            horizontalLineTo(5f)
            curveToRelative(-1.1f, 0f, -2f, 0.9f, -2f, 2f)
            verticalLineToRelative(14f)
            curveToRelative(0f, 1.1f, 0.89f, 2f, 2f, 2f)
            horizontalLineToRelative(14f)
            curveToRelative(1.1f, 0f, 2f, -0.9f, 2f, -2f)
            verticalLineTo(5f)
            curveToRelative(0f, -1.1f, -0.9f, -2f, -2f, -2f)
            close()
            moveTo(19f, 19f)
            horizontalLineTo(5f)
            verticalLineToRelative(-3f)
            horizontalLineToRelative(3.56f)
            curveToRelative(0.69f, 1.19f, 1.97f, 2f, 3.45f, 2f)
            reflectiveCurveToRelative(2.75f, -0.81f, 3.45f, -2f)
            horizontalLineTo(19f)
            verticalLineToRelative(3f)
            close()
            moveTo(19f, 14f)
            horizontalLineToRelative(-4.99f)
            curveToRelative(0f, 1.1f, -0.9f, 2f, -2f, 2f)
            reflectiveCurveToRelative(-2f, -0.9f, -2f, -2f)
            horizontalLineTo(5f)
            verticalLineTo(5f)
            horizontalLineToRelative(14f)
            verticalLineToRelative(9f)
            close()
        }
    }

    val Logout: ImageVector by lazy {
        icon("Logout", autoMirror = true) {
            moveTo(17f, 7f)
            lineToRelative(-1.41f, 1.41f)
            lineTo(18.17f, 11f)
            horizontalLineTo(8f)
            verticalLineToRelative(2f)
            horizontalLineToRelative(10.17f)
            lineToRelative(-2.58f, 2.58f)
            lineTo(17f, 17f)
            lineToRelative(5f, -5f)
            close()
            moveTo(4f, 5f)
            horizontalLineToRelative(8f)
            verticalLineTo(3f)
            horizontalLineTo(4f)
            curveToRelative(-1.1f, 0f, -2f, 0.9f, -2f, 2f)
            verticalLineToRelative(14f)
            curveToRelative(0f, 1.1f, 0.9f, 2f, 2f, 2f)
            horizontalLineToRelative(8f)
            verticalLineToRelative(-2f)
            horizontalLineTo(4f)
            verticalLineTo(5f)
            close()
        }
    }

    val OpenInBrowser: ImageVector by lazy {
        icon("OpenInBrowser") {
            moveTo(19f, 4f)
            horizontalLineTo(5f)
            curveToRelative(-1.11f, 0f, -2f, 0.9f, -2f, 2f)
            verticalLineToRelative(12f)
            curveToRelative(0f, 1.1f, 0.89f, 2f, 2f, 2f)
            horizontalLineToRelative(4f)
            verticalLineToRelative(-2f)
            horizontalLineTo(5f)
            verticalLineTo(8f)
            horizontalLineToRelative(14f)
            verticalLineToRelative(10f)
            horizontalLineToRelative(-4f)
            verticalLineToRelative(2f)
            horizontalLineToRelative(4f)
            curveToRelative(1.1f, 0f, 2f, -0.9f, 2f, -2f)
            verticalLineTo(6f)
            curveToRelative(0f, -1.1f, -0.89f, -2f, -2f, -2f)
            close()
            moveTo(12f, 10f)
            lineToRelative(-4f, 4f)
            horizontalLineToRelative(3f)
            verticalLineToRelative(6f)
            horizontalLineToRelative(2f)
            verticalLineToRelative(-6f)
            horizontalLineToRelative(3f)
            lineToRelative(-4f, -4f)
            close()
        }
    }

    val PersonOutline: ImageVector by lazy {
        icon("PersonOutline") {
            moveTo(12f, 5.9f)
            curveToRelative(1.16f, 0f, 2.1f, 0.94f, 2.1f, 2.1f)
            reflectiveCurveToRelative(-0.94f, 2.1f, -2.1f, 2.1f)
            reflectiveCurveTo(9.9f, 9.16f, 9.9f, 8f)
            reflectiveCurveToRelative(0.94f, -2.1f, 2.1f, -2.1f)
            moveTo(12f, 14.9f)
            curveToRelative(2.97f, 0f, 6.1f, 1.46f, 6.1f, 2.1f)
            verticalLineToRelative(1.1f)
            horizontalLineTo(5.9f)
            verticalLineTo(17f)
            curveToRelative(0f, -0.64f, 3.13f, -2.1f, 6.1f, -2.1f)
            moveTo(12f, 4f)
            curveTo(9.79f, 4f, 8f, 5.79f, 8f, 8f)
            reflectiveCurveToRelative(1.79f, 4f, 4f, 4f)
            reflectiveCurveToRelative(4f, -1.79f, 4f, -4f)
            reflectiveCurveToRelative(-1.79f, -4f, -4f, -4f)
            close()
            moveTo(12f, 13f)
            curveToRelative(-2.67f, 0f, -8f, 1.34f, -8f, 4f)
            verticalLineToRelative(3f)
            horizontalLineToRelative(16f)
            verticalLineToRelative(-3f)
            curveToRelative(0f, -2.66f, -5.33f, -4f, -8f, -4f)
            close()
        }
    }

    val Reply: ImageVector by lazy {
        icon("Reply", autoMirror = true) {
            moveTo(10f, 9f)
            verticalLineTo(5f)
            lineToRelative(-7f, 7f)
            lineToRelative(7f, 7f)
            verticalLineToRelative(-4.1f)
            curveToRelative(5f, 0f, 8.5f, 1.6f, 11f, 5.1f)
            curveToRelative(-1f, -5f, -4f, -10f, -11f, -11f)
            close()
        }
    }

    val Tune: ImageVector by lazy {
        icon("Tune") {
            moveTo(3f, 17f)
            verticalLineToRelative(2f)
            horizontalLineToRelative(6f)
            verticalLineToRelative(-2f)
            horizontalLineTo(3f)
            close()
            moveTo(3f, 5f)
            verticalLineToRelative(2f)
            horizontalLineToRelative(10f)
            verticalLineTo(5f)
            horizontalLineTo(3f)
            close()
            moveTo(13f, 21f)
            verticalLineToRelative(-2f)
            horizontalLineToRelative(8f)
            verticalLineToRelative(-2f)
            horizontalLineToRelative(-8f)
            verticalLineToRelative(-2f)
            horizontalLineToRelative(-2f)
            verticalLineToRelative(6f)
            horizontalLineToRelative(2f)
            close()
            moveTo(7f, 9f)
            verticalLineToRelative(2f)
            horizontalLineTo(3f)
            verticalLineToRelative(2f)
            horizontalLineToRelative(4f)
            verticalLineToRelative(2f)
            horizontalLineToRelative(2f)
            verticalLineTo(9f)
            horizontalLineTo(7f)
            close()
            moveTo(21f, 13f)
            verticalLineToRelative(-2f)
            horizontalLineTo(11f)
            verticalLineToRelative(2f)
            horizontalLineToRelative(10f)
            close()
            moveTo(15f, 9f)
            horizontalLineToRelative(2f)
            verticalLineTo(7f)
            horizontalLineToRelative(4f)
            verticalLineTo(5f)
            horizontalLineToRelative(-4f)
            verticalLineTo(3f)
            horizontalLineToRelative(-2f)
            verticalLineToRelative(6f)
            close()
        }
    }

    val Visibility: ImageVector by lazy {
        icon("Visibility") {
            moveTo(12f, 6f)
            curveToRelative(3.79f, 0f, 7.17f, 2.13f, 8.82f, 5.5f)
            curveTo(19.17f, 14.87f, 15.79f, 17f, 12f, 17f)
            reflectiveCurveToRelative(-7.17f, -2.13f, -8.82f, -5.5f)
            curveTo(4.83f, 8.13f, 8.21f, 6f, 12f, 6f)
            moveTo(12f, 4f)
            curveTo(7f, 4f, 2.73f, 7.11f, 1f, 11.5f)
            curveTo(2.73f, 15.89f, 7f, 19f, 12f, 19f)
            reflectiveCurveToRelative(9.27f, -3.11f, 11f, -7.5f)
            curveTo(21.27f, 7.11f, 17f, 4f, 12f, 4f)
            close()
            moveTo(12f, 9f)
            curveToRelative(1.38f, 0f, 2.5f, 1.12f, 2.5f, 2.5f)
            reflectiveCurveTo(13.38f, 14f, 12f, 14f)
            reflectiveCurveToRelative(-2.5f, -1.12f, -2.5f, -2.5f)
            reflectiveCurveTo(10.62f, 9f, 12f, 9f)
            moveTo(12f, 7f)
            curveToRelative(-2.48f, 0f, -4.5f, 2.02f, -4.5f, 4.5f)
            reflectiveCurveTo(9.52f, 16f, 12f, 16f)
            reflectiveCurveToRelative(4.5f, -2.02f, 4.5f, -4.5f)
            reflectiveCurveTo(14.48f, 7f, 12f, 7f)
            close()
        }
    }

    val VisibilityOff: ImageVector by lazy {
        icon("VisibilityOff") {
            moveTo(12f, 6f)
            curveToRelative(3.79f, 0f, 7.17f, 2.13f, 8.82f, 5.5f)
            curveToRelative(-0.59f, 1.22f, -1.42f, 2.27f, -2.41f, 3.12f)
            lineToRelative(1.41f, 1.41f)
            curveToRelative(1.39f, -1.23f, 2.49f, -2.77f, 3.18f, -4.53f)
            curveTo(21.27f, 7.11f, 17f, 4f, 12f, 4f)
            curveToRelative(-1.27f, 0f, -2.49f, 0.2f, -3.64f, 0.57f)
            lineToRelative(1.65f, 1.65f)
            curveTo(10.66f, 6.09f, 11.32f, 6f, 12f, 6f)
            close()
            moveTo(2.81f, 2.81f)
            lineTo(1.39f, 4.22f)
            lineToRelative(2.27f, 2.27f)
            curveTo(2.46f, 7.77f, 1.54f, 9.52f, 1f, 11.5f)
            curveTo(2.73f, 15.89f, 7f, 19f, 12f, 19f)
            curveToRelative(1.52f, 0f, 2.97f, -0.3f, 4.31f, -0.82f)
            lineToRelative(3.46f, 3.46f)
            lineToRelative(1.41f, -1.41f)
            lineTo(2.81f, 2.81f)
            close()
            moveTo(12f, 17f)
            curveToRelative(-3.79f, 0f, -7.17f, -2.13f, -8.82f, -5.5f)
            curveToRelative(0.64f, -1.32f, 1.56f, -2.44f, 2.66f, -3.33f)
            lineToRelative(1.91f, 1.91f)
            curveTo(7.59f, 10.52f, 7.5f, 11f, 7.5f, 11.5f)
            curveToRelative(0f, 2.48f, 2.02f, 4.5f, 4.5f, 4.5f)
            curveToRelative(0.5f, 0f, 0.98f, -0.09f, 1.42f, -0.25f)
            lineToRelative(1.35f, 1.35f)
            curveTo(13.89f, 16.87f, 12.96f, 17f, 12f, 17f)
            close()
            moveTo(11.84f, 9.02f)
            lineToRelative(3.15f, 3.15f)
            lineToRelative(0.02f, -0.16f)
            curveToRelative(0f, -1.66f, -1.34f, -3f, -3f, -3f)
            lineToRelative(-0.17f, 0.01f)
            close()
        }
    }
}
