package com.example.data

import android.content.Context
import androidx.annotation.StringRes
import com.example.R
import com.example.ui.AppTab

/**
 * Centralized resource mapping for enums and rendered video canvas labels.
 * Uses Android's standard resource resolution:
 * - values-it/ -> Italian
 * - values-fr/ -> French
 * - values/    -> English fallback for all other device languages
 */
object L10n {

    @StringRes
    fun tabLabelRes(tab: AppTab): Int = when (tab) {
        AppTab.RECORD -> R.string.tab_record
        AppTab.TRACKS -> R.string.tab_tracks
        AppTab.VIDEO -> R.string.tab_video
        AppTab.MAPS -> R.string.tab_maps
    }

    @StringRes
    fun tileModeLabelRes(mode: TileMode): Int = when (mode) {
        TileMode.AUTO -> R.string.tile_mode_auto
        TileMode.OFFLINE_ONLY -> R.string.tile_mode_offline
    }

    @StringRes
    fun cameraModeLabelRes(mode: CameraOrientationMode): Int = when (mode) {
        CameraOrientationMode.NORTH_UP -> R.string.cam_mode_north
        CameraOrientationMode.POV -> R.string.cam_mode_pov
    }

    @StringRes
    fun routeColorLabelRes(mode: RouteColorMode): Int = when (mode) {
        RouteColorMode.SOLID -> R.string.color_solid
        RouteColorMode.ELEVATION -> R.string.color_elevation
        RouteColorMode.SPEED -> R.string.color_speed
        RouteColorMode.GRADE -> R.string.color_grade
    }

    @StringRes
    fun photoFilterLabelRes(filter: PhotoPlacementFilter): Int = when (filter) {
        PhotoPlacementFilter.ALL -> R.string.photo_filter_all
        PhotoPlacementFilter.EXIF_GPS -> R.string.photo_filter_exif_gps
        PhotoPlacementFilter.EXIF_TIME -> R.string.photo_filter_exif_time
        PhotoPlacementFilter.MANUAL -> R.string.photo_filter_manual
    }

    @StringRes
    fun photoAddModeLabelRes(mode: PhotoAddMode): Int = when (mode) {
        PhotoAddMode.AUTO_EXIF -> R.string.photo_add_auto
        PhotoAddMode.MANUAL -> R.string.photo_add_manual
    }

    @StringRes
    fun activityShortRes(profile: ActivityProfile): Int = when (profile) {
        ActivityProfile.HIKE -> R.string.activity_hike_short
        ActivityProfile.BIKE -> R.string.activity_bike_short
        ActivityProfile.MOTO -> R.string.activity_moto_short
        ActivityProfile.DRIVE -> R.string.activity_drive_short
        ActivityProfile.CUSTOM -> R.string.activity_custom_short
    }

    @StringRes
    fun activityDisplayRes(profile: ActivityProfile): Int = when (profile) {
        ActivityProfile.HIKE -> R.string.activity_hike
        ActivityProfile.BIKE -> R.string.activity_bike
        ActivityProfile.MOTO -> R.string.activity_moto
        ActivityProfile.DRIVE -> R.string.activity_drive
        ActivityProfile.CUSTOM -> R.string.activity_custom
    }

    @StringRes
    fun viewpointCategoryRes(cat: ViewpointCategory): Int = when (cat) {
        ViewpointCategory.PANORAMA -> R.string.vp_cat_panorama
        ViewpointCategory.PEAK -> R.string.vp_cat_peak
        ViewpointCategory.WATER -> R.string.vp_cat_water
        ViewpointCategory.SHELTER -> R.string.vp_cat_shelter
        ViewpointCategory.PARKING -> R.string.vp_cat_parking
    }

    @StringRes
    fun videoFormatLabelRes(fmt: VideoAspectFormat): Int = when (fmt) {
        VideoAspectFormat.VERTICAL_9_16 -> R.string.video_fmt_vertical
        VideoAspectFormat.SQUARE_1_1 -> R.string.video_fmt_square
        VideoAspectFormat.LANDSCAPE_16_9 -> R.string.video_fmt_landscape
    }

    @StringRes
    fun videoResolutionLabelRes(res: VideoResolution): Int = when (res) {
        VideoResolution.HD_720 -> R.string.video_res_720
        VideoResolution.FHD_1080 -> R.string.video_res_1080
    }

    @StringRes
    fun soundtrackLabelRes(soundtrack: VideoSoundtrack): Int = when (soundtrack) {
        VideoSoundtrack.NONE -> R.string.sound_none
        VideoSoundtrack.CAIRN_DRUMS -> R.string.sound_cairn_drums
        VideoSoundtrack.ALPINE_PULSE -> R.string.sound_alpine_pulse
        VideoSoundtrack.RIDGE_HORIZON -> R.string.sound_ridge_horizon
        VideoSoundtrack.CUSTOM -> R.string.sound_custom
    }

    @StringRes
    fun soundtrackDescRes(soundtrack: VideoSoundtrack): Int = when (soundtrack) {
        VideoSoundtrack.NONE -> R.string.sound_none_desc
        VideoSoundtrack.CAIRN_DRUMS -> R.string.sound_cairn_drums_desc
        VideoSoundtrack.ALPINE_PULSE -> R.string.sound_alpine_pulse_desc
        VideoSoundtrack.RIDGE_HORIZON -> R.string.sound_ridge_horizon_desc
        VideoSoundtrack.CUSTOM -> R.string.sound_custom_desc
    }

    fun matchSourceLabel(context: Context, rawSource: String): String = when (rawSource) {
        "Manuale" -> context.getString(R.string.source_match_manual)
        "Nota campo" -> context.getString(R.string.source_match_field_note)
        "Foto campo" -> context.getString(R.string.source_match_field_photo)
        else -> rawSource
    }

    fun activityLabel(context: Context, rawProfile: String): String = when (rawProfile.trim().lowercase()) {
        "importata gpx", "imported gpx", "gpx importé", "gpx importe" ->
            context.getString(R.string.track_source_imported_gpx)
        "escursionismo", "trekking", "trekking / escursionismo", "trekking / hiking", "hike", "randonnée" ->
            context.getString(R.string.activity_hike)
        "bici / mtb", "bike / mtb", "bici", "bike", "vélo / vtt" ->
            context.getString(R.string.activity_bike)
        "moto", "motorcycle" ->
            context.getString(R.string.activity_moto)
        "auto", "car", "voiture" ->
            context.getString(R.string.activity_drive)
        "personalizzato", "custom", "personnalisé" ->
            context.getString(R.string.activity_custom)
        else -> rawProfile
    }

    fun videoLabels(context: Context): VideoLabels = VideoLabels(
        peakFmt = context.getString(R.string.render_peak).replace("%1\$d", "%d"),
        fieldNote = context.getString(R.string.render_field_note),
        distance = context.getString(R.string.render_distance),
        gain = context.getString(R.string.render_gain),
        elevation = context.getString(R.string.render_elevation),
        maxAlt = context.getString(R.string.render_max_alt),
        maxSpeed = context.getString(R.string.render_max_speed),
        durationFmt = context.getString(R.string.render_duration).replace("%1\$s", "%s"),
        privacyFmt = context.getString(R.string.render_privacy).replace("%1\$d", "%d"),
        start = context.getString(R.string.render_start),
        avgSpeed = context.getString(R.string.render_avg_speed),
        time = context.getString(R.string.render_time),
        photo = context.getString(R.string.render_photo),
        summit = context.getString(R.string.render_summit)
    )
}
