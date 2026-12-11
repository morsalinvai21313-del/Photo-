package com.example.model

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import com.example.R

data class NormalizedRect(
    val left: Float = 0f,
    val top: Float = 0f,
    val right: Float = 1f,
    val bottom: Float = 1f
) {
    val width: Float get() = (right - left).coerceAtLeast(0.05f)
    val height: Float get() = (bottom - top).coerceAtLeast(0.05f)

    fun isFull(): Boolean = left <= 0.001f && top <= 0.001f && right >= 0.999f && bottom >= 0.999f
}

enum class CropAspectRatio(
    @StringRes val labelRes: Int,
    val ratio: Float?
) {
    FREE(R.string.crop_free, null),
    SQUARE(R.string.crop_square, 1f),
    PORTRAIT(R.string.crop_portrait, 4f / 5f),
    LANDSCAPE(R.string.crop_landscape, 16f / 9f),
    RATIO_1_1(R.string.crop_1_1, 1f),
    RATIO_4_5(R.string.crop_4_5, 4f / 5f),
    RATIO_3_4(R.string.crop_3_4, 3f / 4f),
    RATIO_16_9(R.string.crop_16_9, 16f / 9f)
}

data class TransformState(
    val rotationDegrees: Int = 0,
    val straightenDegrees: Float = 0f,
    val flipHorizontal: Boolean = false,
    val flipVertical: Boolean = false,
    val cropRect: NormalizedRect = NormalizedRect(),
    val aspectRatio: CropAspectRatio = CropAspectRatio.FREE
) {
    fun isDefault(): Boolean =
        rotationDegrees % 360 == 0 &&
            straightenDegrees == 0f &&
            !flipHorizontal &&
            !flipVertical &&
            cropRect.isFull()
}

enum class AdjustmentType(
    @StringRes val labelRes: Int,
    val min: Float,
    val max: Float,
    val defaultValue: Float = 0f
) {
    BRIGHTNESS(R.string.adj_brightness, -100f, 100f),
    CONTRAST(R.string.adj_contrast, -100f, 100f),
    SATURATION(R.string.adj_saturation, -100f, 100f),
    TEMPERATURE(R.string.adj_temperature, -100f, 100f),
    TINT(R.string.adj_tint, -100f, 100f),
    EXPOSURE(R.string.adj_exposure, -100f, 100f),
    HIGHLIGHTS(R.string.adj_highlights, -100f, 100f),
    SHADOWS(R.string.adj_shadows, -100f, 100f),
    SHARPNESS(R.string.adj_sharpness, 0f, 100f),
    VIGNETTE(R.string.adj_vignette, 0f, 100f)
}

data class AdjustmentState(
    val brightness: Float = 0f,
    val contrast: Float = 0f,
    val saturation: Float = 0f,
    val temperature: Float = 0f,
    val tint: Float = 0f,
    val exposure: Float = 0f,
    val highlights: Float = 0f,
    val shadows: Float = 0f,
    val sharpness: Float = 0f,
    val vignette: Float = 0f
) {
    fun getValue(type: AdjustmentType): Float = when (type) {
        AdjustmentType.BRIGHTNESS -> brightness
        AdjustmentType.CONTRAST -> contrast
        AdjustmentType.SATURATION -> saturation
        AdjustmentType.TEMPERATURE -> temperature
        AdjustmentType.TINT -> tint
        AdjustmentType.EXPOSURE -> exposure
        AdjustmentType.HIGHLIGHTS -> highlights
        AdjustmentType.SHADOWS -> shadows
        AdjustmentType.SHARPNESS -> sharpness
        AdjustmentType.VIGNETTE -> vignette
    }

    fun withValue(type: AdjustmentType, value: Float): AdjustmentState {
        val clamped = value.coerceIn(type.min, type.max)
        return when (type) {
            AdjustmentType.BRIGHTNESS -> copy(brightness = clamped)
            AdjustmentType.CONTRAST -> copy(contrast = clamped)
            AdjustmentType.SATURATION -> copy(saturation = clamped)
            AdjustmentType.TEMPERATURE -> copy(temperature = clamped)
            AdjustmentType.TINT -> copy(tint = clamped)
            AdjustmentType.EXPOSURE -> copy(exposure = clamped)
            AdjustmentType.HIGHLIGHTS -> copy(highlights = clamped)
            AdjustmentType.SHADOWS -> copy(shadows = clamped)
            AdjustmentType.SHARPNESS -> copy(sharpness = clamped)
            AdjustmentType.VIGNETTE -> copy(vignette = clamped)
        }
    }

    fun isDefault(): Boolean =
        brightness == 0f &&
            contrast == 0f &&
            saturation == 0f &&
            temperature == 0f &&
            tint == 0f &&
            exposure == 0f &&
            highlights == 0f &&
            shadows == 0f &&
            sharpness == 0f &&
            vignette == 0f
}

enum class FilterPreset(@StringRes val labelRes: Int) {
    ORIGINAL(R.string.filter_original),
    WARM(R.string.filter_warm),
    COOL(R.string.filter_cool),
    VINTAGE(R.string.filter_vintage),
    CINEMATIC(R.string.filter_cinematic),
    BW(R.string.filter_bw),
    SOFT(R.string.filter_soft),
    PORTRAIT(R.string.filter_portrait),
    NATURAL(R.string.filter_natural)
}

data class FilterState(
    val preset: FilterPreset = FilterPreset.ORIGINAL,
    val intensity: Float = 100f
) {
    fun isDefault(): Boolean = preset == FilterPreset.ORIGINAL || intensity <= 0f
}

enum class EffectType(@StringRes val labelRes: Int) {
    BLUR(R.string.eff_blur),
    VIGNETTE(R.string.eff_vignette),
    GRAIN(R.string.eff_grain),
    SOFT_GLOW(R.string.eff_soft_glow)
}

data class EffectsState(
    val blur: Float = 0f,
    val vignette: Float = 0f,
    val grain: Float = 0f,
    val softGlow: Float = 0f
) {
    fun getValue(type: EffectType): Float = when (type) {
        EffectType.BLUR -> blur
        EffectType.VIGNETTE -> vignette
        EffectType.GRAIN -> grain
        EffectType.SOFT_GLOW -> softGlow
    }

    fun withValue(type: EffectType, value: Float): EffectsState {
        val clamped = value.coerceIn(0f, 100f)
        return when (type) {
            EffectType.BLUR -> copy(blur = clamped)
            EffectType.VIGNETTE -> copy(vignette = clamped)
            EffectType.GRAIN -> copy(grain = clamped)
            EffectType.SOFT_GLOW -> copy(softGlow = clamped)
        }
    }

    fun isDefault(): Boolean = blur == 0f && vignette == 0f && grain == 0f && softGlow == 0f
}

data class EditorSnapshot(
    val transform: TransformState = TransformState(),
    val adjustments: AdjustmentState = AdjustmentState(),
    val filter: FilterState = FilterState(),
    val effects: EffectsState = EffectsState()
) {
    fun hasChanges(): Boolean =
        !transform.isDefault() ||
            !adjustments.isDefault() ||
            !filter.isDefault() ||
            !effects.isDefault()
}

enum class EditorToolType(
    @StringRes val labelRes: Int,
    @DrawableRes val iconRes: Int
) {
    ADJUST(R.string.ed_tool_adjust, R.drawable.ic_adjust),
    CROP(R.string.ed_tool_crop, R.drawable.ic_crop),
    ROTATE(R.string.ed_tool_rotate, R.drawable.ic_rotate_cw),
    FLIP(R.string.ed_tool_flip, R.drawable.ic_flip_h),
    FILTERS(R.string.ed_tool_filters, R.drawable.ic_filters),
    EFFECTS(R.string.ed_tool_effects, R.drawable.ic_effects),
    BLUR(R.string.ed_tool_blur, R.drawable.ic_blur_bg),
    TEXT(R.string.ed_tool_text, R.drawable.ic_text),
    STICKERS(R.string.ed_tool_stickers, R.drawable.ic_stickers),
    BACKGROUND(R.string.ed_tool_background, R.drawable.ic_background),
    LAYERS(R.string.ed_tool_layers, R.drawable.ic_layers),
    MORE(R.string.ed_tool_more, R.drawable.ic_more_horiz)
}

enum class ExportFormat(val extension: String, val mimeType: String) {
    PNG("png", "image/png"),
    JPG("jpg", "image/jpeg"),
    WEBP("webp", "image/webp")
}

data class ExportResult(
    val fileName: String,
    val width: Int,
    val height: Int,
    val outputUriString: String
)
