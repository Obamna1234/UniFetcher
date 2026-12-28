package com.unifetch.app.util

/**
 * Security (F2, CWE-88): a command template is passed to yt-dlp as-is, and some yt-dlp options can
 * run other programs. Templates the user types are their own business; templates imported from
 * someone else are checked so the user can be warned before importing them.
 *
 * The template is given to yt-dlp as a config file, which yt-dlp splits into words the way a Unix
 * shell does. It is split the same way here, so quotes or backslashes inside an option name
 * (`--ex"ec"`) don't hide it.
 *
 * Pure logic with no Android code, so it can be unit-tested.
 */
object TemplateSafety {
    /** yt-dlp options that can run programs or load code. */
    private val risky =
        listOf(
            "--exec",
            "--exec-before-download",
            "--netrc-cmd",
            "--alias", // makes a new name for any option, including the ones here
            "--external-downloader",
            "--external-downloader-args",
            "--downloader",
            "--downloader-args",
            "--use-postprocessor",
            "--plugin-dirs",
            "--ffmpeg-location",
            "--js-runtimes",
            "--remote-components",
            "--update-to",
            "--config-location",
            "--config-locations",
        )

    /** Real options that are also the start of a risky one. */
    private val harmless = setOf("--netrc", "--update")

    private const val SPACES = " \t\r\n"

    /**
     * The risky options found in [template] (empty if none). yt-dlp accepts shortened option names
     * (like `--exec-bef`) and `--option=value`, so both are caught.
     */
    fun riskyOptions(template: String): List<String> {
        val text = template.removePrefix("\uFEFF")
        val options =
            words(text)
                .map { it.substringBefore('=').lowercase() }
                .filter { it.startsWith("--") && it.length >= 4 && it !in harmless }
                .mapNotNull { word ->
                    risky.firstOrNull { it == word } ?: risky.firstOrNull { it.startsWith(word) }
                }
        return (listOfNotNull(otherEncoding(text)) + options).distinct()
    }

    /**
     * yt-dlp obeys a `# coding: …` first line, and in another encoding (UTF-7, say) plain-looking
     * text can spell out any option, so that line is reported too.
     */
    private fun otherEncoding(text: String): String? {
        val declared =
            Regex("#\\s*coding\\s*:\\s*(\\S+)").matchAt(text.replace("\u0000", ""), 0)
                ?: return null
        val name = declared.groupValues[1].lowercase()
        return if (name == "utf-8" || name == "utf8") null else "# coding: $name"
    }

    /** Splits like Python's `shlex.split(text, comments=True)`, which yt-dlp uses. */
    internal fun words(text: String): List<String> {
        val words = mutableListOf<String>()
        val word = StringBuilder()
        fun endWord() {
            if (word.isNotEmpty()) words.add(word.toString())
            word.clear()
        }
        var i = 0
        while (i < text.length) {
            when (val c = text[i]) {
                in SPACES -> endWord()
                '#' -> {
                    endWord()
                    while (i + 1 < text.length && text[i] != '\n') i++
                }
                '\\' -> if (i + 1 < text.length) word.append(text[++i])
                '\'' ->
                    while (++i < text.length && text[i] != '\'') word.append(text[i])
                '"' ->
                    while (++i < text.length && text[i] != '"') {
                        // Inside double quotes a backslash only escapes a quote or a backslash
                        if (text[i] == '\\' && i + 1 < text.length && text[i + 1] in "\"\\") i++
                        word.append(text[i])
                    }
                else -> word.append(c)
            }
            i++
        }
        endWord()
        return words
    }
}
