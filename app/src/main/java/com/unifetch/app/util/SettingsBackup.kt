package com.unifetch.app.util

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/**
 * Settings export and import (Settings → Troubleshooting). Pure logic with no Android code, so it
 * is unit-tested.
 *
 * Safety rules:
 * - **Allow-list.** Only the settings named in [keys] are ever written to a file or read back.
 *   Everything else is ignored, so a file can't set anything new or sneak in a value.
 * - **Never exported** ([excluded]): cookies and site sessions, the app-lock code and its
 *   settings, saved links and the download queue, folders and storage permissions, the proxy
 *   address (it can hold a password), output templates (they control where files go), and the
 *   app's own internal state. A test makes every stored setting be put in one list or the other.
 * - **Checked on import.** Each value must have the expected type and a sensible range, so a
 *   damaged or hand-edited file can't break the app.
 */
object SettingsBackup {
    const val FORMAT = 1
    const val APP_NAME = "UniFetcher"
    const val MAX_FILE_BYTES = 256 * 1024
    private const val MAX_TEXT = 300

    enum class Type(val code: String) {
        BOOL("b"),
        INT("i"),
        LONG("l"),
        STRING("s"),
    }

    private fun bools(vararg k: String) = k.associateWith { Type.BOOL }

    private fun ints(vararg k: String) = k.associateWith { Type.INT }

    /** The settings that can be exported, with the kind of value each one holds. */
    val keys: Map<String, Type> =
        bools(
            "extract_audio", "create_thumbnail", "configure", "audio_convert", "format_sorting",
            "sub-directory", "subdirectory_playlist_title", "playlist", "notification", "subtitle",
            "embed_subtitle", "keep_subtitle", "auto_subtitle", "translated_subs", "sponsorblock",
            "aria2c", "user_agent", "auto_update", "cellular_download", "rate_limit",
            "disable_preview", "crop_artwork", "embed_thumbnail", "format_selection", "video_clip",
            "download_archive", "embed_metadata", "restrict_filenames", "av1_hardware_accelerated",
            "force_ipv4", "merge_to_mkv", "custom_audio_preset", "multi_audio_stream",
            "secure_screen", "activity_log", "notification_discreet", "auto_sessions",
            "video_finder", "pause_without_vpn", "skip_duplicates", "page_everything",
            "yt-dlp_update", "dynamic_color", "high_contrast",
        ) +
            ints(
                "concurrent_fragments", "dark_theme_value", "audio_convert_format",
                "audio_format_preferred", "audio_quality", "video_format", "quality",
                "convert_subtitle", "update_channel", "download_type_init", "yt-dlp_update_channel",
                "yt-dlp_update_mode", "download_type", "palette_style", "theme_color",
            ) +
            mapOf(
                "storage_min_free" to Type.LONG,
                "yt-dlp_update_interval" to Type.LONG,
                "sorting_fields" to Type.STRING,
                "sub_lang" to Type.STRING,
                "sponsorblock_categories" to Type.STRING,
                "user_agent_string" to Type.STRING,
                "max_rate" to Type.STRING,
            )

    /** Settings that are never exported. Every stored setting is in [keys] or here. */
    val excluded: Set<String> =
        setOf(
            // Accounts and sessions
            "cookies", "session_sites", "task_list", "saved_links", "template_shortcuts",
            // App lock (code, salt, attempts)
            "app_lock_type", "app_lock_hash", "app_lock_salt", "app_lock_algorithm",
            "app_lock_biometric", "app_lock_timeout", "app_lock_failed", "app_lock_lockouts",
            "app_lock_locked_until",
            // Places on this phone, and things that need them
            "download_dir", "audio_dir", "command_directory", "private_directory", "temp_location",
            "sdcard_download", "sd_card_uri",
            // Network details that can hold a password
            "proxy", "proxy_url",
            // Where files go (an imported file must not be able to change that)
            "output_template", "custom_output_template",
            // Tied to templates and language handling on this phone
            "custom_command", "template_id", "language",
            // The app's own state
            "private_mode", "welcome_dialog", "debug", "sponsor_msg_v1", "max_file_size",
            "yt-dlp_init", "yt-dlp_last_update", "yt-dlp_last_check", "yt-dlp_skipped_tag",
            "yt-dlp_pending_tag", "yt-dlp_backup_tag", "yt-dlp_backup_version",
        )

    private val rate = Regex("""^\d{1,9}[KkMmGg]?$""")

    /** Whether [value] is acceptable for [key] (type already matched). */
    private fun valid(key: String, value: Any): Boolean =
        when (value) {
            is Int ->
                when (key) {
                    "concurrent_fragments" -> value in 1..32
                    "theme_color" -> true
                    else -> value in 0..1000
                }
            is Long ->
                when (key) {
                    "storage_min_free" -> value in 0L..(1L shl 40)
                    "yt-dlp_update_interval" -> value in 3_600_000L..(86_400_000L * 365)
                    else -> false
                }
            is String ->
                value.length <= MAX_TEXT &&
                    value.none { it.isISOControl() } &&
                    (key != "max_rate" || rate.matches(value))
            else -> true
        }

    /** The file text for [values]: only allowed settings whose value has the right type. */
    fun toJson(values: Map<String, Any>): String {
        val settings = buildJsonObject {
            for (key in keys.keys.sorted()) {
                val value = values[key] ?: continue
                val type = keys.getValue(key)
                val ok =
                    when (type) {
                        Type.BOOL -> value is Boolean
                        Type.INT -> value is Int
                        Type.LONG -> value is Long
                        Type.STRING -> value is String
                    }
                if (!ok || !valid(key, value)) continue
                put(
                    key,
                    buildJsonObject {
                        put("t", type.code)
                        when (value) {
                            is Boolean -> put("v", value)
                            is Int -> put("v", value)
                            is Long -> put("v", value)
                            is String -> put("v", value)
                        }
                    },
                )
            }
        }
        val root = buildJsonObject {
            put("app", APP_NAME)
            put("format", FORMAT)
            put("settings", settings)
        }
        return Json { prettyPrint = true }.encodeToString(JsonObject.serializer(), root)
    }

    /** What reading a settings file produced. */
    data class Imported(val values: Map<String, Any>, val skipped: Int)

    class BadFileException(message: String) : Exception(message)

    /** Reads a settings file. Unknown, wrongly typed or out-of-range entries are skipped. */
    fun parse(text: String): Result<Imported> = runCatching {
        if (text.length > MAX_FILE_BYTES) throw BadFileException("too big")
        val root =
            try {
                Json.parseToJsonElement(text).jsonObject
            } catch (e: Exception) {
                throw BadFileException("not a settings file")
            }
        if (root["app"]?.jsonPrimitive?.content != APP_NAME) throw BadFileException("not UniFetcher")
        val version = root["format"]?.jsonPrimitive?.intOrNull
        if (version == null || version > FORMAT) throw BadFileException("newer file format")
        val settings =
            (root["settings"] as? JsonObject) ?: throw BadFileException("no settings in file")
        val out = LinkedHashMap<String, Any>()
        var skipped = 0
        for ((key, entry) in settings) {
            val type = keys[key]
            val obj = entry as? JsonObject
            val v = obj?.get("v") as? JsonPrimitive
            if (type == null || obj == null || v == null || obj["t"]?.jsonPrimitive?.content != type.code) {
                skipped++
                continue
            }
            val value: Any? =
                when (type) {
                    Type.BOOL -> if (!v.isString) v.booleanOrNull else null
                    Type.INT -> if (!v.isString) v.intOrNull else null
                    Type.LONG -> if (!v.isString) v.longOrNull else null
                    Type.STRING -> if (v.isString) v.content else null
                }
            if (value == null || !valid(key, value)) skipped++ else out[key] = value
        }
        Imported(out, skipped)
    }
}
