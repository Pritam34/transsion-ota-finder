package io.github.transsionota.finder.core

import android.content.Context
import android.os.Build
import org.json.JSONArray
import org.json.JSONObject

object PresetRepository {

    private val TRANSSION_BRANDS = setOf("infinix", "tecno", "itel")

    fun isCurrentDeviceTranssion(): Boolean {
        val b = Build.BRAND.orEmpty().lowercase()
        val m = Build.MANUFACTURER.orEmpty().lowercase()
        return b in TRANSSION_BRANDS || m in TRANSSION_BRANDS
    }

    fun readCurrentDeviceSummary(): String =
        "${Build.BRAND} ${Build.MODEL} (${Build.DEVICE}) · Android ${Build.VERSION.RELEASE}"

    fun readCurrentDeviceProfile(): DeviceProfile =
        DeviceProfile(
            brand = Build.BRAND.orEmpty(),
            manufacturer = Build.MANUFACTURER.orEmpty(),
            model = Build.MODEL.orEmpty(),
            device = Build.DEVICE.orEmpty(),
            product = Build.PRODUCT.orEmpty(),
            sdkVersion = Build.VERSION.SDK_INT,
            timestamp = Build.TIME / 1000L,
            fingerprint = Build.FINGERPRINT.orEmpty(),
            buildId = Build.DISPLAY.orEmpty(),
            radio = Build.getRadioVersion().orEmpty(),
            bootloader = Build.BOOTLOADER.orEmpty(),
            isCustom = true,
        )

    fun loadPresets(context: Context): List<TranssionPreset> {
        val text = context.assets.open("models_presets.json").bufferedReader(Charsets.UTF_8).use { it.readText() }
        val root = JSONObject(text)
        val arr = root.optJSONArray("models") ?: JSONArray()
        val out = mutableListOf<TranssionPreset>()
        for (i in 0 until arr.length()) {
            val obj = arr.getJSONObject(i)
            val regArr = obj.optJSONArray("regions") ?: JSONArray()
            val regions = mutableListOf<RegionPreset>()
            for (j in 0 until regArr.length()) {
                val r = regArr.getJSONObject(j)
                regions.add(
                    RegionPreset(
                        region = r.getString("region"),
                        product = r.getString("product"),
                        lastKnownTitle = r.optString("last_known_title", ""),
                        lastKnownSize = r.optString("last_known_size", ""),
                    ),
                )
            }
            if (regions.isEmpty()) continue
            out.add(
                TranssionPreset(
                    brand = obj.getString("brand"),
                    marketName = obj.getString("market_name"),
                    device = obj.getString("device"),
                    model = obj.getString("model"),
                    code = obj.getString("code"),
                    sdkDefault = obj.optInt("sdk_default", 34),
                    timestampDefault = obj.optLong("timestamp_default", 1672531200L),
                    regions = regions,
                ),
            )
        }
        return out
    }

    fun toProfile(preset: TranssionPreset, region: RegionPreset): DeviceProfile =
        DeviceProfile(
            brand = preset.brand,
            manufacturer = preset.brand,
            model = preset.model,
            device = preset.device,
            product = region.product,
            sdkVersion = preset.sdkDefault,
            timestamp = preset.timestampDefault,
        )
}
