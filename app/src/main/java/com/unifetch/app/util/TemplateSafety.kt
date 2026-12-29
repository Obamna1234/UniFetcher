package com.unifetch.app.util

/**
 * Security (F2, CWE-88): a command template is passed to yt-dlp as-is, and some yt-dlp options can
 * run other programs or write files anywhere the app can (a written file can be run later, for
 * example as a yt-dlp plugin). Templates the user types are their own business; templates imported from
 * someone else are checked so the user can be warned before importing them.
 *
 * The template is given to yt-dlp as a config file, which yt-dlp splits into words the way a Unix
 * shell does. It is split the same way here, so quotes or backslashes inside an option name
 * (`--ex"ec"`) don't hide it.
 *
 * Pure logic with no Android code, so it can be unit-tested.
 */
object TemplateSafety {
    /** yt-dlp options that can run programs, load code or write to a chosen file. */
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
            "--print-to-file", // writes any text to any file
            "--postprocessor-args",
            "--ppa",
            "--load-info-json",
            "--batch-file",
            "--cookies",
            "--cache-dir",
            "--netrc-location",
            "--enable-file-urls",
        )

    /** Real options that are also the start of a risky one. */
    private val harmless = setOf("--netrc", "--update", "--print")

    private const val SPACES = " \t\r\n"

    /** Short options that take no value, so another short option can follow in the same word. */
    private const val SHORT_FLAGS = "46CFJUceghijknqsvwx"

    /**
     * The risky options found in [template] (empty if none). yt-dlp accepts shortened option names
     * (like `--exec-bef`) and `--option=value`, so both are caught.
     */
    fun riskyOptions(template: String): List<String> {
        val text = template.removePrefix("\uFEFF")
        val words = words(text)
        val options = words.mapNotNull { longOption(it) }
        return (listOfNotNull(otherEncoding(text)) + options + shortOptions(words)).distinct()
    }

    private fun longOption(word: String): String? {
        val name = word.substringBefore('=').lowercase()
        if (!name.startsWith("--") || name.length < 3 || name in harmless) return null
        return risky.firstOrNull { it == name } ?: risky.firstOrNull { it.startsWith(name) }
    }

    /**
     * `-a` (a batch file), and `-o` / `-P` when they point outside the download folder. Also the
     * long forms `--output` / `--paths` of the last two.
     */
    private fun shortOptions(words: List<String>): List<String> =
        words.indices.mapNotNull { i ->
            val word = words[i]
            val next = words.getOrNull(i + 1).orEmpty()
            if (word.startsWith("--")) {
                val name = word.substringBefore('=')
                val option =
                    when {
                        name.length >= 4 && "--output".startsWith(name) -> "-o"
                        name.length >= 4 && "--paths".startsWith(name) -> "-P"
                        else -> return@mapNotNull null
                    }
                val value = if ('=' in word) word.substringAfter('=') else next
                if (leavesFolder(value)) "$option $value" else null
            } else if (word.startsWith("-")) {
                val at = (1 until word.length).firstOrNull { word[it] !in SHORT_FLAGS }
                when (val option = at?.let { word[it] }) {
                    'a' -> "--batch-file"
                    'o', 'P' -> {
                        val value = word.substring(at + 1).ifEmpty { next }
                        if (leavesFolder(value)) "-$option $value" else null
                    }
                    else -> null
                }
            } else null
        }

    /** True for a destination that isn't simply inside the download folder. */
    private fun leavesFolder(value: String): Boolean {
        // yt-dlp allows a "type:" in front, as in -o "subtitle:%(title)s" or -P "temp:/x"
        val path = value.replaceFirst(Regex("^[a-z_]+:"), "")
        return path.startsWith("/") ||
            path.startsWith("~") ||
            '$' in path ||
            ".." in path.split('/')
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
