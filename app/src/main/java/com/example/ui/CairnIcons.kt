package com.example.ui

import androidx.compose.material.icons.materialIcon
import androidx.compose.material.icons.materialPath
import androidx.compose.ui.graphics.vector.ImageVector

/**
 * Embedded lightweight subset of Material Icons used by Cairn,
 * avoiding the ~20 MB material-icons-extended dependency.
 */
object CairnIcons {

    private var _filledLayers: ImageVector? = null
    val FilledLayers: ImageVector
        get() {
            _filledLayers?.let { return it }
            _filledLayers = materialIcon(name = "Filled.Layers") {
                materialPath {
                    moveTo(11.99f, 18.54f)
                    lineToRelative(-7.37f, -5.73f)
                    lineTo(3.0f, 14.07f)
                    lineToRelative(9.0f, 7.0f)
                    lineToRelative(9.0f, -7.0f)
                    lineToRelative(-1.63f, -1.27f)
                    lineToRelative(-7.38f, 5.74f)
                    close()
                    moveTo(12.0f, 16.0f)
                    lineToRelative(7.36f, -5.73f)
                    lineTo(21.0f, 9.0f)
                    lineToRelative(-9.0f, -7.0f)
                    lineToRelative(-9.0f, 7.0f)
                    lineToRelative(1.63f, 1.27f)
                    lineTo(12.0f, 16.0f)
                    close()
                }
            }
            return _filledLayers!!
        }

    private var _filledMovieCreation: ImageVector? = null
    val FilledMovieCreation: ImageVector
        get() {
            _filledMovieCreation?.let { return it }
            _filledMovieCreation = materialIcon(name = "Filled.MovieCreation") {
                materialPath {
                    moveTo(18.0f, 4.0f)
                    lineToRelative(2.0f, 4.0f)
                    horizontalLineToRelative(-3.0f)
                    lineToRelative(-2.0f, -4.0f)
                    horizontalLineToRelative(-2.0f)
                    lineToRelative(2.0f, 4.0f)
                    horizontalLineToRelative(-3.0f)
                    lineToRelative(-2.0f, -4.0f)
                    horizontalLineTo(8.0f)
                    lineToRelative(2.0f, 4.0f)
                    horizontalLineTo(7.0f)
                    lineTo(5.0f, 4.0f)
                    horizontalLineTo(4.0f)
                    curveToRelative(-1.1f, 0.0f, -1.99f, 0.9f, -1.99f, 2.0f)
                    lineTo(2.0f, 18.0f)
                    curveToRelative(0.0f, 1.1f, 0.9f, 2.0f, 2.0f, 2.0f)
                    horizontalLineToRelative(16.0f)
                    curveToRelative(1.1f, 0.0f, 2.0f, -0.9f, 2.0f, -2.0f)
                    verticalLineTo(4.0f)
                    horizontalLineToRelative(-4.0f)
                    close()
                }
            }
            return _filledMovieCreation!!
        }

    private var _filledMyLocation: ImageVector? = null
    val FilledMyLocation: ImageVector
        get() {
            _filledMyLocation?.let { return it }
            _filledMyLocation = materialIcon(name = "Filled.MyLocation") {
                materialPath {
                    moveTo(12.0f, 8.0f)
                    curveToRelative(-2.21f, 0.0f, -4.0f, 1.79f, -4.0f, 4.0f)
                    reflectiveCurveToRelative(1.79f, 4.0f, 4.0f, 4.0f)
                    reflectiveCurveToRelative(4.0f, -1.79f, 4.0f, -4.0f)
                    reflectiveCurveToRelative(-1.79f, -4.0f, -4.0f, -4.0f)
                    close()
                    moveTo(20.94f, 11.0f)
                    curveToRelative(-0.46f, -4.17f, -3.77f, -7.48f, -7.94f, -7.94f)
                    lineTo(13.0f, 1.0f)
                    horizontalLineToRelative(-2.0f)
                    verticalLineToRelative(2.06f)
                    curveTo(6.83f, 3.52f, 3.52f, 6.83f, 3.06f, 11.0f)
                    lineTo(1.0f, 11.0f)
                    verticalLineToRelative(2.0f)
                    horizontalLineToRelative(2.06f)
                    curveToRelative(0.46f, 4.17f, 3.77f, 7.48f, 7.94f, 7.94f)
                    lineTo(11.0f, 23.0f)
                    horizontalLineToRelative(2.0f)
                    verticalLineToRelative(-2.06f)
                    curveToRelative(4.17f, -0.46f, 7.48f, -3.77f, 7.94f, -7.94f)
                    lineTo(23.0f, 13.0f)
                    verticalLineToRelative(-2.0f)
                    horizontalLineToRelative(-2.06f)
                    close()
                    moveTo(12.0f, 19.0f)
                    curveToRelative(-3.87f, 0.0f, -7.0f, -3.13f, -7.0f, -7.0f)
                    reflectiveCurveToRelative(3.13f, -7.0f, 7.0f, -7.0f)
                    reflectiveCurveToRelative(7.0f, 3.13f, 7.0f, 7.0f)
                    reflectiveCurveToRelative(-3.13f, 7.0f, -7.0f, 7.0f)
                    close()
                }
            }
            return _filledMyLocation!!
        }

    private var _filledRoute: ImageVector? = null
    val FilledRoute: ImageVector
        get() {
            _filledRoute?.let { return it }
            _filledRoute = materialIcon(name = "Filled.Route") {
                materialPath {
                    moveTo(19.0f, 15.18f)
                    verticalLineTo(7.0f)
                    curveToRelative(0.0f, -2.21f, -1.79f, -4.0f, -4.0f, -4.0f)
                    reflectiveCurveToRelative(-4.0f, 1.79f, -4.0f, 4.0f)
                    verticalLineToRelative(10.0f)
                    curveToRelative(0.0f, 1.1f, -0.9f, 2.0f, -2.0f, 2.0f)
                    reflectiveCurveToRelative(-2.0f, -0.9f, -2.0f, -2.0f)
                    verticalLineTo(8.82f)
                    curveTo(8.16f, 8.4f, 9.0f, 7.3f, 9.0f, 6.0f)
                    curveToRelative(0.0f, -1.66f, -1.34f, -3.0f, -3.0f, -3.0f)
                    reflectiveCurveTo(3.0f, 4.34f, 3.0f, 6.0f)
                    curveToRelative(0.0f, 1.3f, 0.84f, 2.4f, 2.0f, 2.82f)
                    verticalLineTo(17.0f)
                    curveToRelative(0.0f, 2.21f, 1.79f, 4.0f, 4.0f, 4.0f)
                    reflectiveCurveToRelative(4.0f, -1.79f, 4.0f, -4.0f)
                    verticalLineTo(7.0f)
                    curveToRelative(0.0f, -1.1f, 0.9f, -2.0f, 2.0f, -2.0f)
                    reflectiveCurveToRelative(2.0f, 0.9f, 2.0f, 2.0f)
                    verticalLineToRelative(8.18f)
                    curveToRelative(-1.16f, 0.41f, -2.0f, 1.51f, -2.0f, 2.82f)
                    curveToRelative(0.0f, 1.66f, 1.34f, 3.0f, 3.0f, 3.0f)
                    reflectiveCurveToRelative(3.0f, -1.34f, 3.0f, -3.0f)
                    curveTo(21.0f, 16.7f, 20.16f, 15.6f, 19.0f, 15.18f)
                    close()
                }
            }
            return _filledRoute!!
        }

    private var _addComment: ImageVector? = null
    val AddComment: ImageVector
        get() {
            _addComment?.let { return it }
            _addComment = materialIcon(name = "Outlined.AddComment") {
                materialPath {
                    moveTo(22.0f, 4.0f)
                    curveToRelative(0.0f, -1.1f, -0.9f, -2.0f, -2.0f, -2.0f)
                    lineTo(4.0f, 2.0f)
                    curveToRelative(-1.1f, 0.0f, -2.0f, 0.9f, -2.0f, 2.0f)
                    verticalLineToRelative(12.0f)
                    curveToRelative(0.0f, 1.1f, 0.9f, 2.0f, 2.0f, 2.0f)
                    horizontalLineToRelative(14.0f)
                    lineToRelative(4.0f, 4.0f)
                    lineTo(22.0f, 4.0f)
                    close()
                    moveTo(20.0f, 17.17f)
                    lineTo(18.83f, 16.0f)
                    lineTo(4.0f, 16.0f)
                    lineTo(4.0f, 4.0f)
                    horizontalLineToRelative(16.0f)
                    verticalLineToRelative(13.17f)
                    close()
                    moveTo(13.0f, 5.0f)
                    horizontalLineToRelative(-2.0f)
                    verticalLineToRelative(4.0f)
                    lineTo(7.0f, 9.0f)
                    verticalLineToRelative(2.0f)
                    horizontalLineToRelative(4.0f)
                    verticalLineToRelative(4.0f)
                    horizontalLineToRelative(2.0f)
                    verticalLineToRelative(-4.0f)
                    horizontalLineToRelative(4.0f)
                    lineTo(17.0f, 9.0f)
                    horizontalLineToRelative(-4.0f)
                    close()
                }
            }
            return _addComment!!
        }

    private var _addPhotoAlternate: ImageVector? = null
    val AddPhotoAlternate: ImageVector
        get() {
            _addPhotoAlternate?.let { return it }
            _addPhotoAlternate = materialIcon(name = "Outlined.AddPhotoAlternate") {
                materialPath {
                    moveTo(18.0f, 20.0f)
                    lineTo(4.0f, 20.0f)
                    lineTo(4.0f, 6.0f)
                    horizontalLineToRelative(9.0f)
                    lineTo(13.0f, 4.0f)
                    lineTo(4.0f, 4.0f)
                    curveToRelative(-1.1f, 0.0f, -2.0f, 0.9f, -2.0f, 2.0f)
                    verticalLineToRelative(14.0f)
                    curveToRelative(0.0f, 1.1f, 0.9f, 2.0f, 2.0f, 2.0f)
                    horizontalLineToRelative(14.0f)
                    curveToRelative(1.1f, 0.0f, 2.0f, -0.9f, 2.0f, -2.0f)
                    verticalLineToRelative(-9.0f)
                    horizontalLineToRelative(-2.0f)
                    verticalLineToRelative(9.0f)
                    close()
                    moveTo(10.21f, 16.83f)
                    lineToRelative(-1.96f, -2.36f)
                    lineTo(5.5f, 18.0f)
                    horizontalLineToRelative(11.0f)
                    lineToRelative(-3.54f, -4.71f)
                    close()
                    moveTo(20.0f, 4.0f)
                    lineTo(20.0f, 1.0f)
                    horizontalLineToRelative(-2.0f)
                    verticalLineToRelative(3.0f)
                    horizontalLineToRelative(-3.0f)
                    curveToRelative(0.01f, 0.01f, 0.0f, 2.0f, 0.0f, 2.0f)
                    horizontalLineToRelative(3.0f)
                    verticalLineToRelative(2.99f)
                    curveToRelative(0.01f, 0.01f, 2.0f, 0.0f, 2.0f, 0.0f)
                    lineTo(20.0f, 6.0f)
                    horizontalLineToRelative(3.0f)
                    lineTo(23.0f, 4.0f)
                    horizontalLineToRelative(-3.0f)
                    close()
                }
            }
            return _addPhotoAlternate!!
        }

    private var _altRoute: ImageVector? = null
    val AltRoute: ImageVector
        get() {
            _altRoute?.let { return it }
            _altRoute = materialIcon(name = "Outlined.AltRoute") {
                materialPath {
                    moveTo(9.78f, 11.16f)
                    lineToRelative(-1.42f, 1.42f)
                    curveToRelative(-0.68f, -0.69f, -1.34f, -1.58f, -1.79f, -2.94f)
                    lineToRelative(1.94f, -0.49f)
                    curveTo(8.83f, 10.04f, 9.28f, 10.65f, 9.78f, 11.16f)
                    close()
                    moveTo(11.0f, 6.0f)
                    lineTo(7.0f, 2.0f)
                    lineTo(3.0f, 6.0f)
                    horizontalLineToRelative(3.02f)
                    curveTo(6.04f, 6.81f, 6.1f, 7.54f, 6.21f, 8.17f)
                    lineToRelative(1.94f, -0.49f)
                    curveTo(8.08f, 7.2f, 8.03f, 6.63f, 8.02f, 6.0f)
                    horizontalLineTo(11.0f)
                    close()
                    moveTo(21.0f, 6.0f)
                    lineToRelative(-4.0f, -4.0f)
                    lineToRelative(-4.0f, 4.0f)
                    horizontalLineToRelative(2.99f)
                    curveToRelative(-0.1f, 3.68f, -1.28f, 4.75f, -2.54f, 5.88f)
                    curveToRelative(-0.5f, 0.44f, -1.01f, 0.92f, -1.45f, 1.55f)
                    curveToRelative(-0.34f, -0.49f, -0.73f, -0.88f, -1.13f, -1.24f)
                    lineTo(9.46f, 13.6f)
                    curveTo(10.39f, 14.45f, 11.0f, 15.14f, 11.0f, 17.0f)
                    curveToRelative(0.0f, 0.0f, 0.0f, 0.0f, 0.0f, 0.0f)
                    horizontalLineToRelative(0.0f)
                    verticalLineToRelative(5.0f)
                    horizontalLineToRelative(2.0f)
                    verticalLineToRelative(-5.0f)
                    curveToRelative(0.0f, 0.0f, 0.0f, 0.0f, 0.0f, 0.0f)
                    curveToRelative(0.0f, -2.02f, 0.71f, -2.66f, 1.79f, -3.63f)
                    curveToRelative(1.38f, -1.24f, 3.08f, -2.78f, 3.2f, -7.37f)
                    horizontalLineTo(21.0f)
                    close()
                }
            }
            return _altRoute!!
        }

    private var _arrowDownward: ImageVector? = null
    val ArrowDownward: ImageVector
        get() {
            _arrowDownward?.let { return it }
            _arrowDownward = materialIcon(name = "Outlined.ArrowDownward") {
                materialPath {
                    moveTo(20.0f, 12.0f)
                    lineToRelative(-1.41f, -1.41f)
                    lineTo(13.0f, 16.17f)
                    verticalLineTo(4.0f)
                    horizontalLineToRelative(-2.0f)
                    verticalLineToRelative(12.17f)
                    lineToRelative(-5.58f, -5.59f)
                    lineTo(4.0f, 12.0f)
                    lineToRelative(8.0f, 8.0f)
                    lineToRelative(8.0f, -8.0f)
                    close()
                }
            }
            return _arrowDownward!!
        }

    private var _arrowUpward: ImageVector? = null
    val ArrowUpward: ImageVector
        get() {
            _arrowUpward?.let { return it }
            _arrowUpward = materialIcon(name = "Outlined.ArrowUpward") {
                materialPath {
                    moveTo(4.0f, 12.0f)
                    lineToRelative(1.41f, 1.41f)
                    lineTo(11.0f, 7.83f)
                    verticalLineTo(20.0f)
                    horizontalLineToRelative(2.0f)
                    verticalLineTo(7.83f)
                    lineToRelative(5.58f, 5.59f)
                    lineTo(20.0f, 12.0f)
                    lineToRelative(-8.0f, -8.0f)
                    lineToRelative(-8.0f, 8.0f)
                    close()
                }
            }
            return _arrowUpward!!
        }

    private var _batteryAlert: ImageVector? = null
    val BatteryAlert: ImageVector
        get() {
            _batteryAlert?.let { return it }
            _batteryAlert = materialIcon(name = "Outlined.BatteryAlert") {
                materialPath {
                    moveTo(15.67f, 4.0f)
                    lineTo(14.0f, 4.0f)
                    lineTo(14.0f, 2.0f)
                    horizontalLineToRelative(-4.0f)
                    verticalLineToRelative(2.0f)
                    lineTo(8.33f, 4.0f)
                    curveTo(7.6f, 4.0f, 7.0f, 4.6f, 7.0f, 5.33f)
                    verticalLineToRelative(15.33f)
                    curveTo(7.0f, 21.4f, 7.6f, 22.0f, 8.33f, 22.0f)
                    horizontalLineToRelative(7.33f)
                    curveToRelative(0.74f, 0.0f, 1.34f, -0.6f, 1.34f, -1.33f)
                    lineTo(17.0f, 5.33f)
                    curveTo(17.0f, 4.6f, 16.4f, 4.0f, 15.67f, 4.0f)
                    close()
                    moveTo(13.0f, 18.0f)
                    horizontalLineToRelative(-2.0f)
                    verticalLineToRelative(-2.0f)
                    horizontalLineToRelative(2.0f)
                    verticalLineToRelative(2.0f)
                    close()
                    moveTo(13.0f, 14.0f)
                    horizontalLineToRelative(-2.0f)
                    lineTo(11.0f, 9.0f)
                    horizontalLineToRelative(2.0f)
                    verticalLineToRelative(5.0f)
                    close()
                }
            }
            return _batteryAlert!!
        }

    private var _batterySaver: ImageVector? = null
    val BatterySaver: ImageVector
        get() {
            _batterySaver?.let { return it }
            _batterySaver = materialIcon(name = "Outlined.BatterySaver") {
                materialPath {
                    moveTo(16.0f, 4.0f)
                    horizontalLineToRelative(-2.0f)
                    verticalLineTo(2.0f)
                    horizontalLineToRelative(-4.0f)
                    verticalLineToRelative(2.0f)
                    horizontalLineTo(8.0f)
                    curveTo(7.45f, 4.0f, 7.0f, 4.45f, 7.0f, 5.0f)
                    verticalLineToRelative(16.0f)
                    curveToRelative(0.0f, 0.55f, 0.45f, 1.0f, 1.0f, 1.0f)
                    horizontalLineToRelative(8.0f)
                    curveToRelative(0.55f, 0.0f, 1.0f, -0.45f, 1.0f, -1.0f)
                    verticalLineTo(5.0f)
                    curveTo(17.0f, 4.45f, 16.55f, 4.0f, 16.0f, 4.0f)
                    close()
                    moveTo(15.0f, 14.0f)
                    horizontalLineToRelative(-2.0f)
                    verticalLineToRelative(2.0f)
                    horizontalLineToRelative(-2.0f)
                    verticalLineToRelative(-2.0f)
                    horizontalLineTo(9.0f)
                    verticalLineToRelative(-2.0f)
                    horizontalLineToRelative(2.0f)
                    verticalLineToRelative(-2.0f)
                    horizontalLineToRelative(2.0f)
                    verticalLineToRelative(2.0f)
                    horizontalLineToRelative(2.0f)
                    verticalLineTo(14.0f)
                    close()
                }
            }
            return _batterySaver!!
        }

    private var _cloudDownload: ImageVector? = null
    val CloudDownload: ImageVector
        get() {
            _cloudDownload?.let { return it }
            _cloudDownload = materialIcon(name = "Outlined.CloudDownload") {
                materialPath {
                    moveTo(19.35f, 10.04f)
                    curveTo(18.67f, 6.59f, 15.64f, 4.0f, 12.0f, 4.0f)
                    curveTo(9.11f, 4.0f, 6.6f, 5.64f, 5.35f, 8.04f)
                    curveTo(2.34f, 8.36f, 0.0f, 10.91f, 0.0f, 14.0f)
                    curveToRelative(0.0f, 3.31f, 2.69f, 6.0f, 6.0f, 6.0f)
                    horizontalLineToRelative(13.0f)
                    curveToRelative(2.76f, 0.0f, 5.0f, -2.24f, 5.0f, -5.0f)
                    curveToRelative(0.0f, -2.64f, -2.05f, -4.78f, -4.65f, -4.96f)
                    close()
                    moveTo(19.0f, 18.0f)
                    lineTo(6.0f, 18.0f)
                    curveToRelative(-2.21f, 0.0f, -4.0f, -1.79f, -4.0f, -4.0f)
                    curveToRelative(0.0f, -2.05f, 1.53f, -3.76f, 3.56f, -3.97f)
                    lineToRelative(1.07f, -0.11f)
                    lineToRelative(0.5f, -0.95f)
                    curveTo(8.08f, 7.14f, 9.94f, 6.0f, 12.0f, 6.0f)
                    curveToRelative(2.62f, 0.0f, 4.88f, 1.86f, 5.39f, 4.43f)
                    lineToRelative(0.3f, 1.5f)
                    lineToRelative(1.53f, 0.11f)
                    curveToRelative(1.56f, 0.1f, 2.78f, 1.41f, 2.78f, 2.96f)
                    curveToRelative(0.0f, 1.65f, -1.35f, 3.0f, -3.0f, 3.0f)
                    close()
                    moveTo(13.45f, 10.0f)
                    horizontalLineToRelative(-2.9f)
                    verticalLineToRelative(3.0f)
                    lineTo(8.0f, 13.0f)
                    lineToRelative(4.0f, 4.0f)
                    lineToRelative(4.0f, -4.0f)
                    horizontalLineToRelative(-2.55f)
                    close()
                }
            }
            return _cloudDownload!!
        }

    private var _cloudOff: ImageVector? = null
    val CloudOff: ImageVector
        get() {
            _cloudOff?.let { return it }
            _cloudOff = materialIcon(name = "Outlined.CloudOff") {
                materialPath {
                    moveTo(24.0f, 15.0f)
                    curveToRelative(0.0f, -2.64f, -2.05f, -4.78f, -4.65f, -4.96f)
                    curveTo(18.67f, 6.59f, 15.64f, 4.0f, 12.0f, 4.0f)
                    curveToRelative(-1.33f, 0.0f, -2.57f, 0.36f, -3.65f, 0.97f)
                    lineToRelative(1.49f, 1.49f)
                    curveTo(10.51f, 6.17f, 11.23f, 6.0f, 12.0f, 6.0f)
                    curveToRelative(3.04f, 0.0f, 5.5f, 2.46f, 5.5f, 5.5f)
                    verticalLineToRelative(0.5f)
                    horizontalLineTo(19.0f)
                    curveToRelative(1.66f, 0.0f, 3.0f, 1.34f, 3.0f, 3.0f)
                    curveToRelative(0.0f, 0.99f, -0.48f, 1.85f, -1.21f, 2.4f)
                    lineToRelative(1.41f, 1.41f)
                    curveToRelative(1.09f, -0.92f, 1.8f, -2.27f, 1.8f, -3.81f)
                    close()
                    moveTo(4.41f, 3.86f)
                    lineTo(3.0f, 5.27f)
                    lineToRelative(2.77f, 2.77f)
                    horizontalLineToRelative(-0.42f)
                    curveTo(2.34f, 8.36f, 0.0f, 10.91f, 0.0f, 14.0f)
                    curveToRelative(0.0f, 3.31f, 2.69f, 6.0f, 6.0f, 6.0f)
                    horizontalLineToRelative(11.73f)
                    lineToRelative(2.0f, 2.0f)
                    lineToRelative(1.41f, -1.41f)
                    lineTo(4.41f, 3.86f)
                    close()
                    moveTo(6.0f, 18.0f)
                    curveToRelative(-2.21f, 0.0f, -4.0f, -1.79f, -4.0f, -4.0f)
                    reflectiveCurveToRelative(1.79f, -4.0f, 4.0f, -4.0f)
                    horizontalLineToRelative(1.73f)
                    lineToRelative(8.0f, 8.0f)
                    horizontalLineTo(6.0f)
                    close()
                }
            }
            return _cloudOff!!
        }

    private var _cloudSync: ImageVector? = null
    val CloudSync: ImageVector
        get() {
            _cloudSync?.let { return it }
            _cloudSync = materialIcon(name = "Outlined.CloudSync") {
                materialPath {
                    moveTo(21.5f, 14.98f)
                    curveToRelative(-0.02f, 0.0f, -0.03f, 0.0f, -0.05f, 0.01f)
                    curveTo(21.2f, 13.3f, 19.76f, 12.0f, 18.0f, 12.0f)
                    curveToRelative(-1.4f, 0.0f, -2.6f, 0.83f, -3.16f, 2.02f)
                    curveTo(13.26f, 14.1f, 12.0f, 15.4f, 12.0f, 17.0f)
                    curveToRelative(0.0f, 1.66f, 1.34f, 3.0f, 3.0f, 3.0f)
                    lineToRelative(6.5f, -0.02f)
                    curveToRelative(1.38f, 0.0f, 2.5f, -1.12f, 2.5f, -2.5f)
                    reflectiveCurveTo(22.88f, 14.98f, 21.5f, 14.98f)
                    close()
                    moveTo(21.51f, 18.0f)
                    lineTo(21.51f, 18.0f)
                    lineTo(15.0f, 18.0f)
                    curveToRelative(-0.55f, 0.0f, -1.0f, -0.45f, -1.0f, -1.0f)
                    reflectiveCurveToRelative(0.45f, -1.0f, 1.0f, -1.0f)
                    horizontalLineToRelative(1.25f)
                    verticalLineToRelative(-0.25f)
                    curveToRelative(0.0f, -0.97f, 0.78f, -1.75f, 1.75f, -1.75f)
                    reflectiveCurveToRelative(1.75f, 0.78f, 1.75f, 1.75f)
                    verticalLineTo(17.0f)
                    curveToRelative(0.0f, 0.0f, 1.75f, 0.0f, 1.76f, 0.0f)
                    curveToRelative(0.28f, 0.0f, 0.5f, 0.22f, 0.5f, 0.5f)
                    curveTo(22.0f, 17.77f, 21.78f, 18.0f, 21.51f, 18.0f)
                    close()
                    moveTo(10.0f, 4.26f)
                    verticalLineToRelative(2.09f)
                    curveTo(7.67f, 7.18f, 6.0f, 9.39f, 6.0f, 12.0f)
                    curveToRelative(0.0f, 1.77f, 0.78f, 3.34f, 2.0f, 4.44f)
                    verticalLineTo(14.0f)
                    horizontalLineToRelative(2.0f)
                    verticalLineToRelative(6.0f)
                    horizontalLineTo(4.0f)
                    verticalLineToRelative(-2.0f)
                    horizontalLineToRelative(2.73f)
                    curveTo(5.06f, 16.54f, 4.0f, 14.4f, 4.0f, 12.0f)
                    curveTo(4.0f, 8.27f, 6.55f, 5.15f, 10.0f, 4.26f)
                    close()
                    moveTo(20.0f, 6.0f)
                    horizontalLineToRelative(-2.73f)
                    curveToRelative(1.43f, 1.26f, 2.41f, 3.01f, 2.66f, 5.0f)
                    lineToRelative(-2.02f, 0.0f)
                    curveTo(17.68f, 9.64f, 16.98f, 8.45f, 16.0f, 7.56f)
                    verticalLineTo(10.0f)
                    horizontalLineToRelative(-2.0f)
                    verticalLineTo(4.0f)
                    horizontalLineToRelative(6.0f)
                    verticalLineTo(6.0f)
                    close()
                }
            }
            return _cloudSync!!
        }

    private var _comment: ImageVector? = null
    val Comment: ImageVector
        get() {
            _comment?.let { return it }
            _comment = materialIcon(name = "Outlined.Comment") {
                materialPath {
                    moveTo(21.99f, 4.0f)
                    curveToRelative(0.0f, -1.1f, -0.89f, -2.0f, -1.99f, -2.0f)
                    lineTo(4.0f, 2.0f)
                    curveToRelative(-1.1f, 0.0f, -2.0f, 0.9f, -2.0f, 2.0f)
                    verticalLineToRelative(12.0f)
                    curveToRelative(0.0f, 1.1f, 0.9f, 2.0f, 2.0f, 2.0f)
                    horizontalLineToRelative(14.0f)
                    lineToRelative(4.0f, 4.0f)
                    lineToRelative(-0.01f, -18.0f)
                    close()
                    moveTo(20.0f, 4.0f)
                    verticalLineToRelative(13.17f)
                    lineTo(18.83f, 16.0f)
                    lineTo(4.0f, 16.0f)
                    lineTo(4.0f, 4.0f)
                    horizontalLineToRelative(16.0f)
                    close()
                    moveTo(6.0f, 12.0f)
                    horizontalLineToRelative(12.0f)
                    verticalLineToRelative(2.0f)
                    lineTo(6.0f, 14.0f)
                    close()
                    moveTo(6.0f, 9.0f)
                    horizontalLineToRelative(12.0f)
                    verticalLineToRelative(2.0f)
                    lineTo(6.0f, 11.0f)
                    close()
                    moveTo(6.0f, 6.0f)
                    horizontalLineToRelative(12.0f)
                    verticalLineToRelative(2.0f)
                    lineTo(6.0f, 8.0f)
                    close()
                }
            }
            return _comment!!
        }

    private var _compare: ImageVector? = null
    val Compare: ImageVector
        get() {
            _compare?.let { return it }
            _compare = materialIcon(name = "Outlined.Compare") {
                materialPath {
                    moveTo(10.0f, 3.0f)
                    lineTo(5.0f, 3.0f)
                    curveToRelative(-1.1f, 0.0f, -2.0f, 0.9f, -2.0f, 2.0f)
                    verticalLineToRelative(14.0f)
                    curveToRelative(0.0f, 1.1f, 0.9f, 2.0f, 2.0f, 2.0f)
                    horizontalLineToRelative(5.0f)
                    verticalLineToRelative(2.0f)
                    horizontalLineToRelative(2.0f)
                    lineTo(12.0f, 1.0f)
                    horizontalLineToRelative(-2.0f)
                    verticalLineToRelative(2.0f)
                    close()
                    moveTo(10.0f, 18.0f)
                    lineTo(5.0f, 18.0f)
                    lineToRelative(5.0f, -6.0f)
                    verticalLineToRelative(6.0f)
                    close()
                    moveTo(19.0f, 3.0f)
                    horizontalLineToRelative(-5.0f)
                    verticalLineToRelative(2.0f)
                    horizontalLineToRelative(5.0f)
                    verticalLineToRelative(13.0f)
                    lineToRelative(-5.0f, -6.0f)
                    verticalLineToRelative(9.0f)
                    horizontalLineToRelative(5.0f)
                    curveToRelative(1.1f, 0.0f, 2.0f, -0.9f, 2.0f, -2.0f)
                    lineTo(21.0f, 5.0f)
                    curveToRelative(0.0f, -1.1f, -0.9f, -2.0f, -2.0f, -2.0f)
                    close()
                }
            }
            return _compare!!
        }

    private var _deleteSweep: ImageVector? = null
    val DeleteSweep: ImageVector
        get() {
            _deleteSweep?.let { return it }
            _deleteSweep = materialIcon(name = "Outlined.DeleteSweep") {
                materialPath {
                    moveTo(15.0f, 16.0f)
                    horizontalLineToRelative(4.0f)
                    verticalLineToRelative(2.0f)
                    horizontalLineToRelative(-4.0f)
                    close()
                    moveTo(15.0f, 8.0f)
                    horizontalLineToRelative(7.0f)
                    verticalLineToRelative(2.0f)
                    horizontalLineToRelative(-7.0f)
                    close()
                    moveTo(15.0f, 12.0f)
                    horizontalLineToRelative(6.0f)
                    verticalLineToRelative(2.0f)
                    horizontalLineToRelative(-6.0f)
                    close()
                    moveTo(3.0f, 18.0f)
                    curveToRelative(0.0f, 1.1f, 0.9f, 2.0f, 2.0f, 2.0f)
                    horizontalLineToRelative(6.0f)
                    curveToRelative(1.1f, 0.0f, 2.0f, -0.9f, 2.0f, -2.0f)
                    lineTo(13.0f, 8.0f)
                    lineTo(3.0f, 8.0f)
                    verticalLineToRelative(10.0f)
                    close()
                    moveTo(5.0f, 10.0f)
                    horizontalLineToRelative(6.0f)
                    verticalLineToRelative(8.0f)
                    lineTo(5.0f, 18.0f)
                    verticalLineToRelative(-8.0f)
                    close()
                    moveTo(10.0f, 4.0f)
                    lineTo(6.0f, 4.0f)
                    lineTo(5.0f, 5.0f)
                    lineTo(2.0f, 5.0f)
                    verticalLineToRelative(2.0f)
                    horizontalLineToRelative(12.0f)
                    lineTo(14.0f, 5.0f)
                    horizontalLineToRelative(-3.0f)
                    close()
                }
            }
            return _deleteSweep!!
        }

    private var _explore: ImageVector? = null
    val Explore: ImageVector
        get() {
            _explore?.let { return it }
            _explore = materialIcon(name = "Outlined.Explore") {
                materialPath {
                    moveTo(12.0f, 2.0f)
                    curveTo(6.48f, 2.0f, 2.0f, 6.48f, 2.0f, 12.0f)
                    reflectiveCurveToRelative(4.48f, 10.0f, 10.0f, 10.0f)
                    reflectiveCurveToRelative(10.0f, -4.48f, 10.0f, -10.0f)
                    reflectiveCurveTo(17.52f, 2.0f, 12.0f, 2.0f)
                    close()
                    moveTo(12.0f, 20.0f)
                    curveToRelative(-4.41f, 0.0f, -8.0f, -3.59f, -8.0f, -8.0f)
                    reflectiveCurveToRelative(3.59f, -8.0f, 8.0f, -8.0f)
                    reflectiveCurveToRelative(8.0f, 3.59f, 8.0f, 8.0f)
                    reflectiveCurveToRelative(-3.59f, 8.0f, -8.0f, 8.0f)
                    close()
                    moveTo(6.5f, 17.5f)
                    lineToRelative(7.51f, -3.49f)
                    lineTo(17.5f, 6.5f)
                    lineTo(9.99f, 9.99f)
                    lineTo(6.5f, 17.5f)
                    close()
                    moveTo(12.0f, 10.9f)
                    curveToRelative(0.61f, 0.0f, 1.1f, 0.49f, 1.1f, 1.1f)
                    reflectiveCurveToRelative(-0.49f, 1.1f, -1.1f, 1.1f)
                    reflectiveCurveToRelative(-1.1f, -0.49f, -1.1f, -1.1f)
                    reflectiveCurveToRelative(0.49f, -1.1f, 1.1f, -1.1f)
                    close()
                }
            }
            return _explore!!
        }

    private var _fileUpload: ImageVector? = null
    val FileUpload: ImageVector
        get() {
            _fileUpload?.let { return it }
            _fileUpload = materialIcon(name = "Outlined.FileUpload") {
                materialPath {
                    moveTo(18.0f, 15.0f)
                    verticalLineToRelative(3.0f)
                    horizontalLineTo(6.0f)
                    verticalLineToRelative(-3.0f)
                    horizontalLineTo(4.0f)
                    verticalLineToRelative(3.0f)
                    curveToRelative(0.0f, 1.1f, 0.9f, 2.0f, 2.0f, 2.0f)
                    horizontalLineToRelative(12.0f)
                    curveToRelative(1.1f, 0.0f, 2.0f, -0.9f, 2.0f, -2.0f)
                    verticalLineToRelative(-3.0f)
                    horizontalLineTo(18.0f)
                    close()
                    moveTo(7.0f, 9.0f)
                    lineToRelative(1.41f, 1.41f)
                    lineTo(11.0f, 7.83f)
                    verticalLineTo(16.0f)
                    horizontalLineToRelative(2.0f)
                    verticalLineTo(7.83f)
                    lineToRelative(2.59f, 2.58f)
                    lineTo(17.0f, 9.0f)
                    lineToRelative(-5.0f, -5.0f)
                    lineTo(7.0f, 9.0f)
                    close()
                }
            }
            return _fileUpload!!
        }

    private var _flag: ImageVector? = null
    val Flag: ImageVector
        get() {
            _flag?.let { return it }
            _flag = materialIcon(name = "Outlined.Flag") {
                materialPath {
                    moveTo(12.36f, 6.0f)
                    lineToRelative(0.4f, 2.0f)
                    horizontalLineTo(18.0f)
                    verticalLineToRelative(6.0f)
                    horizontalLineToRelative(-3.36f)
                    lineToRelative(-0.4f, -2.0f)
                    horizontalLineTo(7.0f)
                    verticalLineTo(6.0f)
                    horizontalLineToRelative(5.36f)
                    moveTo(14.0f, 4.0f)
                    horizontalLineTo(5.0f)
                    verticalLineToRelative(17.0f)
                    horizontalLineToRelative(2.0f)
                    verticalLineToRelative(-7.0f)
                    horizontalLineToRelative(5.6f)
                    lineToRelative(0.4f, 2.0f)
                    horizontalLineToRelative(7.0f)
                    verticalLineTo(6.0f)
                    horizontalLineToRelative(-5.6f)
                    lineTo(14.0f, 4.0f)
                    close()
                }
            }
            return _flag!!
        }

    private var _landscape: ImageVector? = null
    val Landscape: ImageVector
        get() {
            _landscape?.let { return it }
            _landscape = materialIcon(name = "Outlined.Landscape") {
                materialPath {
                    moveTo(14.0f, 6.0f)
                    lineToRelative(-4.22f, 5.63f)
                    lineToRelative(1.25f, 1.67f)
                    lineTo(14.0f, 9.33f)
                    lineTo(19.0f, 16.0f)
                    horizontalLineToRelative(-8.46f)
                    lineToRelative(-4.01f, -5.37f)
                    lineTo(1.0f, 18.0f)
                    horizontalLineToRelative(22.0f)
                    lineTo(14.0f, 6.0f)
                    close()
                    moveTo(5.0f, 16.0f)
                    lineToRelative(1.52f, -2.03f)
                    lineTo(8.04f, 16.0f)
                    horizontalLineTo(5.0f)
                    close()
                }
            }
            return _landscape!!
        }

    private var _layers: ImageVector? = null
    val Layers: ImageVector
        get() {
            _layers?.let { return it }
            _layers = materialIcon(name = "Outlined.Layers") {
                materialPath {
                    moveTo(11.99f, 18.54f)
                    lineToRelative(-7.37f, -5.73f)
                    lineTo(3.0f, 14.07f)
                    lineToRelative(9.0f, 7.0f)
                    lineToRelative(9.0f, -7.0f)
                    lineToRelative(-1.63f, -1.27f)
                    close()
                    moveTo(12.0f, 16.0f)
                    lineToRelative(7.36f, -5.73f)
                    lineTo(21.0f, 9.0f)
                    lineToRelative(-9.0f, -7.0f)
                    lineToRelative(-9.0f, 7.0f)
                    lineToRelative(1.63f, 1.27f)
                    lineTo(12.0f, 16.0f)
                    close()
                    moveTo(12.0f, 4.53f)
                    lineTo(17.74f, 9.0f)
                    lineTo(12.0f, 13.47f)
                    lineTo(6.26f, 9.0f)
                    lineTo(12.0f, 4.53f)
                    close()
                }
            }
            return _layers!!
        }

    private var _map: ImageVector? = null
    val Map: ImageVector
        get() {
            _map?.let { return it }
            _map = materialIcon(name = "Outlined.Map") {
                materialPath {
                    moveTo(20.5f, 3.0f)
                    lineToRelative(-0.16f, 0.03f)
                    lineTo(15.0f, 5.1f)
                    lineTo(9.0f, 3.0f)
                    lineTo(3.36f, 4.9f)
                    curveToRelative(-0.21f, 0.07f, -0.36f, 0.25f, -0.36f, 0.48f)
                    lineTo(3.0f, 20.5f)
                    curveToRelative(0.0f, 0.28f, 0.22f, 0.5f, 0.5f, 0.5f)
                    lineToRelative(0.16f, -0.03f)
                    lineTo(9.0f, 18.9f)
                    lineToRelative(6.0f, 2.1f)
                    lineToRelative(5.64f, -1.9f)
                    curveToRelative(0.21f, -0.07f, 0.36f, -0.25f, 0.36f, -0.48f)
                    lineTo(21.0f, 3.5f)
                    curveToRelative(0.0f, -0.28f, -0.22f, -0.5f, -0.5f, -0.5f)
                    close()
                    moveTo(10.0f, 5.47f)
                    lineToRelative(4.0f, 1.4f)
                    verticalLineToRelative(11.66f)
                    lineToRelative(-4.0f, -1.4f)
                    lineTo(10.0f, 5.47f)
                    close()
                    moveTo(5.0f, 6.46f)
                    lineToRelative(3.0f, -1.01f)
                    verticalLineToRelative(11.7f)
                    lineToRelative(-3.0f, 1.16f)
                    lineTo(5.0f, 6.46f)
                    close()
                    moveTo(19.0f, 17.54f)
                    lineToRelative(-3.0f, 1.01f)
                    lineTo(16.0f, 6.86f)
                    lineToRelative(3.0f, -1.16f)
                    verticalLineToRelative(11.84f)
                    close()
                }
            }
            return _map!!
        }

    private var _movieCreation: ImageVector? = null
    val MovieCreation: ImageVector
        get() {
            _movieCreation?.let { return it }
            _movieCreation = materialIcon(name = "Outlined.MovieCreation") {
                materialPath {
                    moveTo(5.76f, 10.0f)
                    horizontalLineTo(20.0f)
                    verticalLineToRelative(8.0f)
                    horizontalLineTo(4.0f)
                    verticalLineTo(6.47f)
                    moveTo(22.0f, 4.0f)
                    horizontalLineToRelative(-4.0f)
                    lineToRelative(2.0f, 4.0f)
                    horizontalLineToRelative(-3.0f)
                    lineToRelative(-2.0f, -4.0f)
                    horizontalLineToRelative(-2.0f)
                    lineToRelative(2.0f, 4.0f)
                    horizontalLineToRelative(-3.0f)
                    lineToRelative(-2.0f, -4.0f)
                    horizontalLineTo(8.0f)
                    lineToRelative(2.0f, 4.0f)
                    horizontalLineTo(7.0f)
                    lineTo(5.0f, 4.0f)
                    horizontalLineTo(4.0f)
                    curveToRelative(-1.1f, 0.0f, -2.0f, 0.9f, -2.0f, 2.0f)
                    verticalLineToRelative(12.0f)
                    curveToRelative(0.0f, 1.1f, 0.9f, 2.0f, 2.0f, 2.0f)
                    horizontalLineToRelative(16.0f)
                    curveToRelative(1.1f, 0.0f, 2.0f, -0.9f, 2.0f, -2.0f)
                    verticalLineTo(4.0f)
                    close()
                }
            }
            return _movieCreation!!
        }

    private var _musicNote: ImageVector? = null
    val MusicNote: ImageVector
        get() {
            _musicNote?.let { return it }
            _musicNote = materialIcon(name = "Outlined.MusicNote") {
                materialPath {
                    moveTo(12.0f, 3.0f)
                    lineToRelative(0.01f, 10.55f)
                    curveToRelative(-0.59f, -0.34f, -1.27f, -0.55f, -2.0f, -0.55f)
                    curveTo(7.79f, 13.0f, 6.0f, 14.79f, 6.0f, 17.0f)
                    reflectiveCurveToRelative(1.79f, 4.0f, 4.01f, 4.0f)
                    reflectiveCurveTo(14.0f, 19.21f, 14.0f, 17.0f)
                    lineTo(14.0f, 7.0f)
                    horizontalLineToRelative(4.0f)
                    lineTo(18.0f, 3.0f)
                    horizontalLineToRelative(-6.0f)
                    close()
                    moveTo(10.01f, 19.0f)
                    curveToRelative(-1.1f, 0.0f, -2.0f, -0.9f, -2.0f, -2.0f)
                    reflectiveCurveToRelative(0.9f, -2.0f, 2.0f, -2.0f)
                    reflectiveCurveToRelative(2.0f, 0.9f, 2.0f, 2.0f)
                    reflectiveCurveToRelative(-0.9f, 2.0f, -2.0f, 2.0f)
                    close()
                }
            }
            return _musicNote!!
        }

    private var _myLocation: ImageVector? = null
    val MyLocation: ImageVector
        get() {
            _myLocation?.let { return it }
            _myLocation = materialIcon(name = "Outlined.MyLocation") {
                materialPath {
                    moveTo(12.0f, 8.0f)
                    curveToRelative(-2.21f, 0.0f, -4.0f, 1.79f, -4.0f, 4.0f)
                    reflectiveCurveToRelative(1.79f, 4.0f, 4.0f, 4.0f)
                    reflectiveCurveToRelative(4.0f, -1.79f, 4.0f, -4.0f)
                    reflectiveCurveToRelative(-1.79f, -4.0f, -4.0f, -4.0f)
                    close()
                    moveTo(20.94f, 11.0f)
                    curveToRelative(-0.46f, -4.17f, -3.77f, -7.48f, -7.94f, -7.94f)
                    lineTo(13.0f, 1.0f)
                    horizontalLineToRelative(-2.0f)
                    verticalLineToRelative(2.06f)
                    curveTo(6.83f, 3.52f, 3.52f, 6.83f, 3.06f, 11.0f)
                    lineTo(1.0f, 11.0f)
                    verticalLineToRelative(2.0f)
                    horizontalLineToRelative(2.06f)
                    curveToRelative(0.46f, 4.17f, 3.77f, 7.48f, 7.94f, 7.94f)
                    lineTo(11.0f, 23.0f)
                    horizontalLineToRelative(2.0f)
                    verticalLineToRelative(-2.06f)
                    curveToRelative(4.17f, -0.46f, 7.48f, -3.77f, 7.94f, -7.94f)
                    lineTo(23.0f, 13.0f)
                    verticalLineToRelative(-2.0f)
                    horizontalLineToRelative(-2.06f)
                    close()
                    moveTo(12.0f, 19.0f)
                    curveToRelative(-3.87f, 0.0f, -7.0f, -3.13f, -7.0f, -7.0f)
                    reflectiveCurveToRelative(3.13f, -7.0f, 7.0f, -7.0f)
                    reflectiveCurveToRelative(7.0f, 3.13f, 7.0f, 7.0f)
                    reflectiveCurveToRelative(-3.13f, 7.0f, -7.0f, 7.0f)
                    close()
                }
            }
            return _myLocation!!
        }

    private var _navigation: ImageVector? = null
    val Navigation: ImageVector
        get() {
            _navigation?.let { return it }
            _navigation = materialIcon(name = "Outlined.Navigation") {
                materialPath {
                    moveTo(12.0f, 7.27f)
                    lineToRelative(4.28f, 10.43f)
                    lineToRelative(-3.47f, -1.53f)
                    lineToRelative(-0.81f, -0.36f)
                    lineToRelative(-0.81f, 0.36f)
                    lineToRelative(-3.47f, 1.53f)
                    lineTo(12.0f, 7.27f)
                    moveTo(12.0f, 2.0f)
                    lineTo(4.5f, 20.29f)
                    lineToRelative(0.71f, 0.71f)
                    lineTo(12.0f, 18.0f)
                    lineToRelative(6.79f, 3.0f)
                    lineToRelative(0.71f, -0.71f)
                    lineTo(12.0f, 2.0f)
                    close()
                }
            }
            return _navigation!!
        }

    private var _pause: ImageVector? = null
    val Pause: ImageVector
        get() {
            _pause?.let { return it }
            _pause = materialIcon(name = "Outlined.Pause") {
                materialPath {
                    moveTo(6.0f, 19.0f)
                    horizontalLineToRelative(4.0f)
                    lineTo(10.0f, 5.0f)
                    lineTo(6.0f, 5.0f)
                    verticalLineToRelative(14.0f)
                    close()
                    moveTo(14.0f, 5.0f)
                    verticalLineToRelative(14.0f)
                    horizontalLineToRelative(4.0f)
                    lineTo(18.0f, 5.0f)
                    horizontalLineToRelative(-4.0f)
                    close()
                }
            }
            return _pause!!
        }

    private var _remove: ImageVector? = null
    val Remove: ImageVector
        get() {
            _remove?.let { return it }
            _remove = materialIcon(name = "Outlined.Remove") {
                materialPath {
                    moveTo(19.0f, 13.0f)
                    horizontalLineTo(5.0f)
                    verticalLineToRelative(-2.0f)
                    horizontalLineToRelative(14.0f)
                    verticalLineToRelative(2.0f)
                    close()
                }
            }
            return _remove!!
        }

    private var _route: ImageVector? = null
    val Route: ImageVector
        get() {
            _route?.let { return it }
            _route = materialIcon(name = "Outlined.Route") {
                materialPath {
                    moveTo(19.0f, 15.18f)
                    verticalLineTo(7.0f)
                    curveToRelative(0.0f, -2.21f, -1.79f, -4.0f, -4.0f, -4.0f)
                    reflectiveCurveToRelative(-4.0f, 1.79f, -4.0f, 4.0f)
                    verticalLineToRelative(10.0f)
                    curveToRelative(0.0f, 1.1f, -0.9f, 2.0f, -2.0f, 2.0f)
                    reflectiveCurveToRelative(-2.0f, -0.9f, -2.0f, -2.0f)
                    verticalLineTo(8.82f)
                    curveTo(8.16f, 8.4f, 9.0f, 7.3f, 9.0f, 6.0f)
                    curveToRelative(0.0f, -1.66f, -1.34f, -3.0f, -3.0f, -3.0f)
                    reflectiveCurveTo(3.0f, 4.34f, 3.0f, 6.0f)
                    curveToRelative(0.0f, 1.3f, 0.84f, 2.4f, 2.0f, 2.82f)
                    verticalLineTo(17.0f)
                    curveToRelative(0.0f, 2.21f, 1.79f, 4.0f, 4.0f, 4.0f)
                    reflectiveCurveToRelative(4.0f, -1.79f, 4.0f, -4.0f)
                    verticalLineTo(7.0f)
                    curveToRelative(0.0f, -1.1f, 0.9f, -2.0f, 2.0f, -2.0f)
                    reflectiveCurveToRelative(2.0f, 0.9f, 2.0f, 2.0f)
                    verticalLineToRelative(8.18f)
                    curveToRelative(-1.16f, 0.41f, -2.0f, 1.51f, -2.0f, 2.82f)
                    curveToRelative(0.0f, 1.66f, 1.34f, 3.0f, 3.0f, 3.0f)
                    reflectiveCurveToRelative(3.0f, -1.34f, 3.0f, -3.0f)
                    curveTo(21.0f, 16.7f, 20.16f, 15.6f, 19.0f, 15.18f)
                    close()
                    moveTo(6.0f, 7.0f)
                    curveTo(5.45f, 7.0f, 5.0f, 6.55f, 5.0f, 6.0f)
                    reflectiveCurveToRelative(0.45f, -1.0f, 1.0f, -1.0f)
                    reflectiveCurveToRelative(1.0f, 0.45f, 1.0f, 1.0f)
                    reflectiveCurveTo(6.55f, 7.0f, 6.0f, 7.0f)
                    close()
                    moveTo(18.0f, 19.0f)
                    curveToRelative(-0.55f, 0.0f, -1.0f, -0.45f, -1.0f, -1.0f)
                    reflectiveCurveToRelative(0.45f, -1.0f, 1.0f, -1.0f)
                    reflectiveCurveToRelative(1.0f, 0.45f, 1.0f, 1.0f)
                    reflectiveCurveTo(18.55f, 19.0f, 18.0f, 19.0f)
                    close()
                }
            }
            return _route!!
        }

    private var _shield: ImageVector? = null
    val Shield: ImageVector
        get() {
            _shield?.let { return it }
            _shield = materialIcon(name = "Outlined.Shield") {
                materialPath {
                    moveTo(12.0f, 2.0f)
                    lineTo(4.0f, 5.0f)
                    verticalLineToRelative(6.09f)
                    curveToRelative(0.0f, 5.05f, 3.41f, 9.76f, 8.0f, 10.91f)
                    curveToRelative(4.59f, -1.15f, 8.0f, -5.86f, 8.0f, -10.91f)
                    verticalLineTo(5.0f)
                    lineTo(12.0f, 2.0f)
                    close()
                    moveTo(18.0f, 11.09f)
                    curveToRelative(0.0f, 4.0f, -2.55f, 7.7f, -6.0f, 8.83f)
                    curveToRelative(-3.45f, -1.13f, -6.0f, -4.82f, -6.0f, -8.83f)
                    verticalLineToRelative(-4.7f)
                    lineToRelative(6.0f, -2.25f)
                    lineToRelative(6.0f, 2.25f)
                    verticalLineTo(11.09f)
                    close()
                }
            }
            return _shield!!
        }

    private var _stop: ImageVector? = null
    val Stop: ImageVector
        get() {
            _stop?.let { return it }
            _stop = materialIcon(name = "Outlined.Stop") {
                materialPath {
                    moveTo(16.0f, 8.0f)
                    verticalLineToRelative(8.0f)
                    horizontalLineTo(8.0f)
                    verticalLineTo(8.0f)
                    horizontalLineToRelative(8.0f)
                    moveToRelative(2.0f, -2.0f)
                    horizontalLineTo(6.0f)
                    verticalLineToRelative(12.0f)
                    horizontalLineToRelative(12.0f)
                    verticalLineTo(6.0f)
                    close()
                }
            }
            return _stop!!
        }

    private var _straighten: ImageVector? = null
    val Straighten: ImageVector
        get() {
            _straighten?.let { return it }
            _straighten = materialIcon(name = "Outlined.Straighten") {
                materialPath {
                    moveTo(21.0f, 6.0f)
                    horizontalLineTo(3.0f)
                    curveTo(1.9f, 6.0f, 1.0f, 6.9f, 1.0f, 8.0f)
                    verticalLineToRelative(8.0f)
                    curveToRelative(0.0f, 1.1f, 0.9f, 2.0f, 2.0f, 2.0f)
                    horizontalLineToRelative(18.0f)
                    curveToRelative(1.1f, 0.0f, 2.0f, -0.9f, 2.0f, -2.0f)
                    verticalLineTo(8.0f)
                    curveTo(23.0f, 6.9f, 22.1f, 6.0f, 21.0f, 6.0f)
                    close()
                    moveTo(21.0f, 16.0f)
                    horizontalLineTo(3.0f)
                    verticalLineTo(8.0f)
                    horizontalLineToRelative(2.0f)
                    verticalLineToRelative(4.0f)
                    horizontalLineToRelative(2.0f)
                    verticalLineTo(8.0f)
                    horizontalLineToRelative(2.0f)
                    verticalLineToRelative(4.0f)
                    horizontalLineToRelative(2.0f)
                    verticalLineTo(8.0f)
                    horizontalLineToRelative(2.0f)
                    verticalLineToRelative(4.0f)
                    horizontalLineToRelative(2.0f)
                    verticalLineTo(8.0f)
                    horizontalLineToRelative(2.0f)
                    verticalLineToRelative(4.0f)
                    horizontalLineToRelative(2.0f)
                    verticalLineTo(8.0f)
                    horizontalLineToRelative(2.0f)
                    verticalLineTo(16.0f)
                    close()
                }
            }
            return _straighten!!
        }

    private var _terrain: ImageVector? = null
    val Terrain: ImageVector
        get() {
            _terrain?.let { return it }
            _terrain = materialIcon(name = "Outlined.Terrain") {
                materialPath {
                    moveTo(14.0f, 6.0f)
                    lineToRelative(-4.22f, 5.63f)
                    lineToRelative(1.25f, 1.67f)
                    lineTo(14.0f, 9.33f)
                    lineTo(19.0f, 16.0f)
                    horizontalLineToRelative(-8.46f)
                    lineToRelative(-4.01f, -5.37f)
                    lineTo(1.0f, 18.0f)
                    horizontalLineToRelative(22.0f)
                    lineTo(14.0f, 6.0f)
                    close()
                    moveTo(5.0f, 16.0f)
                    lineToRelative(1.52f, -2.03f)
                    lineTo(8.04f, 16.0f)
                    horizontalLineTo(5.0f)
                    close()
                }
            }
            return _terrain!!
        }

    private var _tune: ImageVector? = null
    val Tune: ImageVector
        get() {
            _tune?.let { return it }
            _tune = materialIcon(name = "Outlined.Tune") {
                materialPath {
                    moveTo(3.0f, 17.0f)
                    verticalLineToRelative(2.0f)
                    horizontalLineToRelative(6.0f)
                    verticalLineToRelative(-2.0f)
                    lineTo(3.0f, 17.0f)
                    close()
                    moveTo(3.0f, 5.0f)
                    verticalLineToRelative(2.0f)
                    horizontalLineToRelative(10.0f)
                    lineTo(13.0f, 5.0f)
                    lineTo(3.0f, 5.0f)
                    close()
                    moveTo(13.0f, 21.0f)
                    verticalLineToRelative(-2.0f)
                    horizontalLineToRelative(8.0f)
                    verticalLineToRelative(-2.0f)
                    horizontalLineToRelative(-8.0f)
                    verticalLineToRelative(-2.0f)
                    horizontalLineToRelative(-2.0f)
                    verticalLineToRelative(6.0f)
                    horizontalLineToRelative(2.0f)
                    close()
                    moveTo(7.0f, 9.0f)
                    verticalLineToRelative(2.0f)
                    lineTo(3.0f, 11.0f)
                    verticalLineToRelative(2.0f)
                    horizontalLineToRelative(4.0f)
                    verticalLineToRelative(2.0f)
                    horizontalLineToRelative(2.0f)
                    lineTo(9.0f, 9.0f)
                    lineTo(7.0f, 9.0f)
                    close()
                    moveTo(21.0f, 13.0f)
                    verticalLineToRelative(-2.0f)
                    lineTo(11.0f, 11.0f)
                    verticalLineToRelative(2.0f)
                    horizontalLineToRelative(10.0f)
                    close()
                    moveTo(15.0f, 9.0f)
                    horizontalLineToRelative(2.0f)
                    lineTo(17.0f, 7.0f)
                    horizontalLineToRelative(4.0f)
                    lineTo(21.0f, 5.0f)
                    horizontalLineToRelative(-4.0f)
                    lineTo(17.0f, 3.0f)
                    horizontalLineToRelative(-2.0f)
                    verticalLineToRelative(6.0f)
                    close()
                }
            }
            return _tune!!
        }

    private var _volumeOff: ImageVector? = null
    val VolumeOff: ImageVector
        get() {
            _volumeOff?.let { return it }
            _volumeOff = materialIcon(name = "Outlined.VolumeOff") {
                materialPath {
                    moveTo(4.34f, 2.93f)
                    lineTo(2.93f, 4.34f)
                    lineTo(7.29f, 8.7f)
                    lineTo(7.0f, 9.0f)
                    lineTo(3.0f, 9.0f)
                    verticalLineToRelative(6.0f)
                    horizontalLineToRelative(4.0f)
                    lineToRelative(5.0f, 5.0f)
                    verticalLineToRelative(-6.59f)
                    lineToRelative(4.18f, 4.18f)
                    curveToRelative(-0.65f, 0.49f, -1.38f, 0.88f, -2.18f, 1.11f)
                    verticalLineToRelative(2.06f)
                    curveToRelative(1.34f, -0.3f, 2.57f, -0.92f, 3.61f, -1.75f)
                    lineToRelative(2.05f, 2.05f)
                    lineToRelative(1.41f, -1.41f)
                    lineTo(4.34f, 2.93f)
                    close()
                    moveTo(10.0f, 15.17f)
                    lineTo(7.83f, 13.0f)
                    lineTo(5.0f, 13.0f)
                    verticalLineToRelative(-2.0f)
                    horizontalLineToRelative(2.83f)
                    lineToRelative(0.88f, -0.88f)
                    lineTo(10.0f, 11.41f)
                    verticalLineToRelative(3.76f)
                    close()
                    moveTo(19.0f, 12.0f)
                    curveToRelative(0.0f, 0.82f, -0.15f, 1.61f, -0.41f, 2.34f)
                    lineToRelative(1.53f, 1.53f)
                    curveToRelative(0.56f, -1.17f, 0.88f, -2.48f, 0.88f, -3.87f)
                    curveToRelative(0.0f, -4.28f, -2.99f, -7.86f, -7.0f, -8.77f)
                    verticalLineToRelative(2.06f)
                    curveToRelative(2.89f, 0.86f, 5.0f, 3.54f, 5.0f, 6.71f)
                    close()
                    moveTo(12.0f, 4.0f)
                    lineToRelative(-1.88f, 1.88f)
                    lineTo(12.0f, 7.76f)
                    close()
                    moveTo(16.5f, 12.0f)
                    curveToRelative(0.0f, -1.77f, -1.02f, -3.29f, -2.5f, -4.03f)
                    verticalLineToRelative(1.79f)
                    lineToRelative(2.48f, 2.48f)
                    curveToRelative(0.01f, -0.08f, 0.02f, -0.16f, 0.02f, -0.24f)
                    close()
                }
            }
            return _volumeOff!!
        }

    private var _wifi: ImageVector? = null
    val Wifi: ImageVector
        get() {
            _wifi?.let { return it }
            _wifi = materialIcon(name = "Outlined.Wifi") {
                materialPath {
                    moveTo(1.0f, 9.0f)
                    lineToRelative(2.0f, 2.0f)
                    curveToRelative(4.97f, -4.97f, 13.03f, -4.97f, 18.0f, 0.0f)
                    lineToRelative(2.0f, -2.0f)
                    curveTo(16.93f, 2.93f, 7.08f, 2.93f, 1.0f, 9.0f)
                    close()
                    moveTo(9.0f, 17.0f)
                    lineToRelative(3.0f, 3.0f)
                    lineToRelative(3.0f, -3.0f)
                    curveToRelative(-1.65f, -1.66f, -4.34f, -1.66f, -6.0f, 0.0f)
                    close()
                    moveTo(5.0f, 13.0f)
                    lineToRelative(2.0f, 2.0f)
                    curveToRelative(2.76f, -2.76f, 7.24f, -2.76f, 10.0f, 0.0f)
                    lineToRelative(2.0f, -2.0f)
                    curveTo(15.14f, 9.14f, 8.87f, 9.14f, 5.0f, 13.0f)
                    close()
                }
            }
            return _wifi!!
        }

    private var _photoCamera: ImageVector? = null
    val PhotoCamera: ImageVector
        get() {
            _photoCamera?.let { return it }
            _photoCamera = materialIcon(name = "Outlined.PhotoCamera") {
                materialPath {
                    moveTo(9.0f, 2.0f)
                    lineTo(7.17f, 4.0f)
                    horizontalLineTo(4.0f)
                    curveToRelative(-1.1f, 0.0f, -2.0f, 0.9f, -2.0f, 2.0f)
                    verticalLineToRelative(12.0f)
                    curveToRelative(0.0f, 1.1f, 0.9f, 2.0f, 2.0f, 2.0f)
                    horizontalLineToRelative(16.0f)
                    curveToRelative(1.1f, 0.0f, 2.0f, -0.9f, 2.0f, -2.0f)
                    verticalLineTo(6.0f)
                    curveToRelative(0.0f, -1.1f, -0.9f, -2.0f, -2.0f, -2.0f)
                    horizontalLineToRelative(-3.17f)
                    lineTo(15.0f, 2.0f)
                    horizontalLineTo(9.0f)
                    close()
                    moveTo(12.0f, 17.0f)
                    curveToRelative(-2.76f, 0.0f, -5.0f, -2.24f, -5.0f, -5.0f)
                    reflectiveCurveToRelative(2.24f, -5.0f, 5.0f, -5.0f)
                    reflectiveCurveToRelative(5.0f, 2.24f, 5.0f, 5.0f)
                    reflectiveCurveToRelative(-2.24f, 5.0f, -5.0f, 5.0f)
                    close()
                    moveTo(12.0f, 9.0f)
                    curveToRelative(-1.66f, 0.0f, -3.0f, 1.34f, -3.0f, 3.0f)
                    reflectiveCurveToRelative(1.34f, 3.0f, 3.0f, 3.0f)
                    reflectiveCurveToRelative(3.0f, -1.34f, 3.0f, -3.0f)
                    reflectiveCurveToRelative(-1.34f, -3.0f, -3.0f, -3.0f)
                    close()
                }
            }
            return _photoCamera!!
        }

}
