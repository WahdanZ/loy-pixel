package io.github.wahdanz.loypixel.protocol

/**
 * Hardware compatibility database (port of COMPATIBILITY_DB in loy_pixel/hardware.py). Every entry
 * says HOW we know: verified = run on that exact panel by a maintainer; reported = a third-party
 * project reports it; static = only read from the vendor app; broken = known to fail.
 */
object Compatibility {
    const val VERIFIED = "verified"
    const val REPORTED = "reported"
    const val STATIC = "static"
    const val BROKEN = "broken"

    data class Entry(
        val id: String,
        val matchModel: String,
        val matchVersion: String,
        val name: String,
        val resolution: String,
        val status: String,
        val features: Map<String, String>,
        val notes: String,
    )

    val DB = listOf(
        Entry(
            "exyc-a-2.8.7", "EXYC-A", "V2.8.7", "LOY 64x64 desk display (EXYC-A, firmware V2.8.7)", "64x64", VERIFIED,
            linkedMapOf(
                "connect_handshake" to VERIFIED, "brightness" to VERIFIED, "power" to VERIFIED, "rtc_sync" to VERIFIED,
                "gif_upload" to VERIFIED, "hardware_rtc_clock" to VERIFIED, "slot_double_buffer" to VERIFIED,
                "format_flash_repair" to VERIFIED, "stop_and_wait_transfer" to VERIFIED, "sliding_window_transfer" to BROKEN,
                "on_device_schedule" to BROKEN, "text_program" to STATIC, "builtin_games" to STATIC, "music_spectrum" to STATIC,
                "brightness_schedule_on_display" to STATIC, "power_schedule_on_display" to STATIC,
                "program_key_query" to REPORTED, "canvas_mode" to REPORTED,
            ),
            "Sliding-window transfers (swnd > 1) wedge the BLE receiver until a USB power cycle. " +
                "PERIOD_PRO on-device schedules showed the factory logo and broke Slot 2 switching.",
        ),
        Entry(
            "exyc-a-2.8.8", "EXYC-A", "V2.8.8", "LOY SPACE / LOY PLAY panel (EXYC-A, firmware V2.8.8)", "64x64", REPORTED,
            linkedMapOf("gif_upload" to REPORTED, "program_key_query" to REPORTED, "play_queue_query" to REPORTED),
            "Reported by insanemal/popledder (Apache-2.0). Not tested by LOY Pixel maintainers.",
        ),
        Entry(
            "loy-space-backpack", "", "", "LOY SPACE LED backpacks (Nyan Gear, LOY Bags, Gelrova and other rebrands)", "64x64 (some 32x32)", REPORTED,
            linkedMapOf("gif_upload" to REPORTED, "brightness" to REPORTED, "power" to REPORTED, "canvas_mode" to REPORTED),
            "Same aa55ffff framing reported by third-party projects. Some backpack firmwares use a different, legacy " +
                "chunk layout that LOY Pixel does not implement.",
        ),
    )

    /** Look-alike displays that speak a different protocol. */
    val NOT_COMPATIBLE = listOf(
        "iDotMatrix (IDM-*)" to "Different GATT service and framing",
        "iPixel Color / BK Light" to "Different UUIDs and framing",
        "Ulanzi / AWTRIX clocks" to "Wi-Fi ESP32 firmware, no BLE YS protocol",
    )

    /** Same rule as match_firmware(): model AND version must both contain the entry's markers. */
    fun match(model: String?, version: String?): Entry? {
        val m = model.orEmpty().uppercase()
        val v = version.orEmpty().uppercase()
        return DB.firstOrNull { e ->
            e.matchModel.isNotEmpty() && m.contains(e.matchModel) && e.matchVersion.isNotEmpty() && v.contains(e.matchVersion)
        }
    }
}
