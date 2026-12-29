package com.unifetch.app.util

/**
 * Security (F2, CWE-88): a command template is passed to yt-dlp as-is, and many yt-dlp options can
 * run other programs or write files anywhere the app can (a written file can be run later, for
 * example as a yt-dlp plugin). Templates the user types are their own business; templates imported
 * from someone else are checked so the user can be warned before importing them.
 *
 * The check lists what is known to be harmless and reports everything else: a list of dangerous
 * options always missed some. A warning doesn't stop the import, so reporting too much is safe.
 *
 * The template is given to yt-dlp as a config file, which yt-dlp splits into words the way a Unix
 * shell does. It is split the same way here, so quotes or backslashes inside an option name
 * (`--ex"ec"`) don't hide it.
 *
 * Pure logic with no Android code, so it can be unit-tested.
 */
object TemplateSafety {
    /**
     * Long options that only choose what to download and how to process it. Only full names count:
     * a shortened one is reported. Before adding one, check it can't run a program, load code or
     * write to a chosen path, also indirectly (like `--parse-metadata`, which can move files).
     */
    private val harmless =
        """
        --format --format-sort --format-sort-force --prefer-free-formats --merge-output-format
        --extract-audio --audio-format --audio-quality --remux-video --recode-video
        --audio-multistreams --video-multistreams
        --embed-subs --embed-thumbnail --embed-metadata --add-metadata --embed-chapters
        --add-chapters --embed-info-json --no-embed-subs --no-embed-thumbnail --no-embed-metadata
        --write-subs --write-auto-subs --write-auto-sub --sub-langs --sub-lang --sub-format
        --convert-subs --write-thumbnail --convert-thumbnails --write-info-json --write-description
        --no-playlist --yes-playlist --playlist-items --playlist-start --playlist-end
        --playlist-reverse --playlist-random --flat-playlist --max-downloads
        --match-filters --date --dateafter --datebefore --age-limit --max-filesize --min-filesize
        --restrict-filenames --windows-filenames --trim-filenames --mtime --no-mtime
        --no-overwrites --force-overwrites --continue --no-continue --part --no-part
        --limit-rate --retries --fragment-retries --concurrent-fragments --socket-timeout
        --sleep-interval --max-sleep-interval --force-ipv4 --force-ipv6
        --user-agent --referer --add-headers --add-header --extractor-args --geo-bypass
        --sponsorblock-remove --sponsorblock-mark --split-chapters --remove-chapters
        --download-sections --force-keyframes-at-cuts --live-from-start --wait-for-video
        --hls-use-mpegts --preset-alias
        --newline --no-warnings --ignore-errors --no-abort-on-error --quiet --verbose
        --progress --no-progress --simulate --print --list-formats --no-exec
        """
            .split(Regex("\\s+"))
            .filter { it.isNotEmpty() }
            .toSet()

    /** Harmless short options that take no value, so another one can follow in the same word. */
    private const val SHORT_FLAGS = "46Fciqsvwx"

    /** Harmless short options that take a value (the rest of the word, or the next word). */
    private const val SHORT_WITH_VALUE = "INORSfrt"

    private const val SPACES = " \t\r\n"

    /** The options in [template] that aren't known to be harmless (empty if none). */
    fun riskyOptions(template: String): List<String> {
        val text = template.removePrefix("\uFEFF")
        val words = words(text)
        val options =
            words.indices.mapNotNull { i -> check(words[i], words.getOrNull(i + 1).orEmpty()) }
        return (listOfNotNull(otherEncoding(text)) + options).distinct()
    }

    /** What to report for [word] (followed by [next]), or null if it's fine. */
    private fun check(word: String, next: String): String? {
        if (word.startsWith("--")) {
            val name = word.substringBefore('=')
            val value = if ('=' in word) word.substringAfter('=') else next
            return when {
                word == "--" || name in harmless -> null
                name == "--output" -> output(value)
                else -> name
            }
        }
        if (!word.startsWith("-") || word == "-") return null // a value or an address
        for (at in 1 until word.length) {
            when (val option = word[at]) {
                in SHORT_FLAGS -> continue
                in SHORT_WITH_VALUE -> return null
                'o' -> return output(word.substring(at + 1).ifEmpty { next })
                else -> return "-$option"
            }
        }
        return null
    }

    /** A file name template is only harmless if it can't lead out of the download folder. */
    private fun output(template: String): String? =
        if (template.startsWith("~") || template.any { it == '/' || it == '\\' || it == '$' })
            "-o $template"
        else null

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
