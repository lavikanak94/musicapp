package com.mochy.android.lyrics

import org.json.JSONObject
import org.w3c.dom.Element
import org.w3c.dom.Node
import org.xml.sax.InputSource
import java.io.StringReader
import javax.xml.parsers.DocumentBuilderFactory
import javax.xml.parsers.ParserConfigurationException

object LrcParser {
    private val lineTimeRegex = Regex("""\[(\d{1,2}):(\d{2})(?:[.:](\d{1,3}))?]""")
    private val wordTimeRegex = Regex("""<(\d{1,2}):(\d{2})(?:[.:](\d{1,3}))?>([^<]+)""")
    private val metaTagRegex = Regex("""^\[(?:ar|ti|al|by|offset|re|ve|length):.*]$""", RegexOption.IGNORE_CASE)

    fun parse(raw: String, source: String = "LRCLIB"): ParsedLyrics {
        val text = raw.trim()
        if (!isUsableLyricLineText(text)) {
            return ParsedLyrics(emptyList(), isSynced = false, isWordSynced = false, source = source)
        }
        if (text.startsWith("{")) {
            val lp = parseLyricsPlusJson(text, source)
            if (lp.lines.isNotEmpty()) return lp
        }
        if (text.contains("<tt", ignoreCase = true) && text.contains("<p", ignoreCase = true)) {
            val ttml = parseTtml(text, source)
            if (ttml.lines.isNotEmpty()) return ttml
        }
        return parseLrc(text, source)
    }

    fun parseLyricsPlusJson(json: String, source: String = "LyricsPlus"): ParsedLyrics {
        val root = runCatching { JSONObject(json) }.getOrNull()
            ?: return ParsedLyrics(emptyList(), isSynced = false, isWordSynced = false, source = source)
        val type = root.optString("type").lowercase()
        val isWordType = type == "word" || type == "syllable"
        val meta = root.optJSONObject("metadata")
        val writers = mutableListOf<String>()
        val wArr = meta?.optJSONArray("songWriters")
        if (wArr != null) {
            for (i in 0 until wArr.length()) {
                wArr.optString(i).trim().takeIf { it.isNotEmpty() }?.let { writers += it }
            }
        }
        val metaSource = meta?.optString("source").orEmpty()
        val officialApple = metaSource.contains("apple", ignoreCase = true)

        val arr = root.optJSONArray("lyrics")
            ?: return ParsedLyrics(emptyList(), isSynced = false, isWordSynced = false, source = source)

        val lines = mutableListOf<LyricLine>()
        var anyWords = false

        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val lineStart = obj.optLong("time", 0L)
            val lineDur = obj.optLong("duration", 0L)
            val lineEnd = if (lineDur > 0L) lineStart + lineDur else 0L
            val fullText = obj.optString("text").trim()
            if (fullText.isEmpty()) continue

            val el = obj.optJSONObject("element")
            val singer = el?.optString("singer").orEmpty().ifEmpty { el?.optString("agent").orEmpty() }
            val isBgLine = el?.optBoolean("isBackground", false) == true

            val words = mutableListOf<LyricWord>()
            val bgWords = mutableListOf<LyricWord>()
            val sylArr = obj.optJSONArray("syllabus")
            if (sylArr != null && sylArr.length() > 0) {
                for (j in 0 until sylArr.length()) {
                    val s = sylArr.optJSONObject(j) ?: continue
                    val wt = s.optString("text")
                    if (wt.isEmpty()) continue
                    val ws = s.optLong("time", lineStart)
                    val wd = s.optLong("duration", 320L).coerceAtLeast(1L)
                    val bg = s.optBoolean("isBackground", false)
                    val lw = LyricWord(wt, ws, ws + wd, bg)
                    if (bg) bgWords += lw else words += lw
                }
            }
            if (words.isNotEmpty() || bgWords.isNotEmpty()) anyWords = true

            // Keep background vocal tucked cleanly under the preceding main line when marked as a bg line.
            if (isBgLine && lines.isNotEmpty()) {
                val prev = lines.removeAt(lines.lastIndex)
                val mergedBgText = listOf(prev.backgroundText, fullText).filter { it.isNotEmpty() }.joinToString(" ")
                val mergedBgWords = prev.backgroundWords + bgWords + words
                lines += prev.copy(
                    endMs = maxOf(prev.endMs, lineEnd),
                    backgroundText = mergedBgText,
                    backgroundWords = mergedBgWords,
                )
            } else {
                val bgText = bgWords.joinToString("") { it.text }.trim()
                lines += LyricLine(
                    startMs = lineStart,
                    endMs = lineEnd,
                    text = fullText,
                    words = words,
                    agent = singer,
                    backgroundText = bgText,
                    backgroundWords = bgWords,
                )
            }
        }

        val sorted = assignSecondaryAgents(extractParenthesizedBackgroundVocals(lines.sortedBy { it.startMs }))
        return ParsedLyrics(
            lines = sorted,
            isSynced = sorted.isNotEmpty(),
            isWordSynced = anyWords && (isWordType || sorted.any { it.words.size > 1 || it.backgroundWords.size > 1 }),
            isOfficialTtml = officialApple && anyWords,
            source = if (officialApple) "LyricsPlus • Apple" else source,
            formatTag = if (anyWords && (isWordType || sorted.any { it.words.size > 1 })) "Word" else "LRC",
            songWriters = writers,
        )
    }

    fun parseTtml(xml: String, source: String = "TTML"): ParsedLyrics {
        val doc = runCatching {
            val factory = DocumentBuilderFactory.newInstance().apply {
                isNamespaceAware = false
                isCoalescing = false
                runCatching { isExpandEntityReferences = false }
                runCatching { isXIncludeAware = false }
                fun trySetFeature(name: String, value: Boolean) {
                    try {
                        setFeature(name, value)
                    } catch (_: ParserConfigurationException) {
                    } catch (_: UnsupportedOperationException) {
                    }
                }
                trySetFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
                trySetFeature("http://xml.org/sax/features/external-general-entities", false)
                trySetFeature("http://xml.org/sax/features/external-parameter-entities", false)
                trySetFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false)
            }
            factory.newDocumentBuilder().parse(InputSource(StringReader(xml)))
        }.getOrNull() ?: return parseTtmlFallbackRegex(xml, source)

        val agentTypes = mutableMapOf<String, String>()
        val agentNodes = doc.getElementsByTagName("ttm:agent")
        for (aIdx in 0 until agentNodes.length) {
            val el = agentNodes.item(aIdx) as? Element ?: continue
            val id = el.getAttribute("xml:id").ifEmpty { el.getAttribute("id") }.trim().lowercase()
            val type = el.getAttribute("type").trim().lowercase()
            if (id.isNotEmpty() && type.isNotEmpty()) agentTypes[id] = type
        }

        val songWriters = mutableListOf<String>()
        fun addWriters(raw: String) {
            for (part in raw.split(",", "&", ";")) {
                val clean = part.trim()
                if (clean.isNotEmpty() && !songWriters.any { it.equals(clean, ignoreCase = true) }) {
                    songWriters += clean
                }
            }
        }
        for (tagName in listOf("songwriter", "writer")) {
            val wNodes = doc.getElementsByTagName(tagName)
            for (wi in 0 until wNodes.length) {
                addWriters(wNodes.item(wi)?.textContent.orEmpty())
            }
        }

        val hasAppleNs = xml.contains("music.apple.com/lyric-ttml-internal", ignoreCase = true) ||
            xml.contains("composer.betterlyrics.org/ttml", ignoreCase = true)
        val lines = mutableListOf<LyricLine>()
        var anyWords = false

        val pNodes = doc.getElementsByTagName("p")
        for (i in 0 until pNodes.length) {
            val pEl = pNodes.item(i) as? Element ?: continue
            val pBeginAttr = pEl.getAttribute("begin")
            val pStart = parseTtmlTime(pBeginAttr)
            if (pStart == null) {
                val plainCredit = pEl.textContent.orEmpty().trim()
                val cm = Regex("""^(?:written\s+by|songwriters?|credits)\s*:\s*(.+)$""", RegexOption.IGNORE_CASE)
                    .matchEntire(plainCredit)
                if (cm != null) addWriters(cm.groupValues[1])
                continue
            }
            val pEnd = parseTtmlTime(pEl.getAttribute("end")) ?: (pStart + 3_000L)
            val agent = pEl.getAttribute("ttm:agent").ifEmpty { pEl.getAttribute("agent") }.trim()
            val pRole = pEl.getAttribute("ttm:role").ifEmpty { pEl.getAttribute("role") }.lowercase()
            if (pRole == "x-translation" || pRole == "x-roman") continue

            val pBg = pRole == "x-bg"

            val leadWords = mutableListOf<LyricWord>()
            val bgWords = mutableListOf<LyricWord>()
            val plainLead = StringBuilder()
            val plainBg = StringBuilder()

            fun walk(node: Node, inheritedBg: Boolean, curBegin: Long?, curEnd: Long?) {
                val children = node.childNodes
                for (cIdx in 0 until children.length) {
                    val child = children.item(cIdx)
                    when (child.nodeType) {
                        Node.TEXT_NODE, Node.CDATA_SECTION_NODE -> {
                            val txt = child.nodeValue.orEmpty()
                            if (txt.isEmpty()) continue
                            val targetList = if (inheritedBg) bgWords else leadWords
                            if (txt.isBlank()) {
                                // Ignore pretty-printed XML newlines/indentation between inline spans so
                                // split words like "<span>Good</span>\n    <span>bye</span>" stay in ONE WordGroup.
                                // Preserve genuine inline spaces/tabs (no newline).
                                val isPrettyPrintBreak = txt.contains('\n') || txt.contains('\r')
                                if (!isPrettyPrintBreak && targetList.isNotEmpty() && !targetList.last().text.endsWith(" ")) {
                                    val prev = targetList.removeAt(targetList.lastIndex)
                                    targetList += prev.copy(text = prev.text + " ")
                                }
                            } else if (curBegin != null) {
                                val ws = curBegin
                                val we = maxOf(curEnd ?: (ws + 320L), ws + 1L)
                                targetList += LyricWord(txt, ws, we, inheritedBg)
                            } else {
                                if (inheritedBg) plainBg.append(txt) else plainLead.append(txt)
                            }
                        }
                        Node.ELEMENT_NODE -> {
                            val el = child as Element
                            val tag = el.tagName.lowercase()
                            if (tag == "br") {
                                val targetList = if (inheritedBg) bgWords else leadWords
                                if (targetList.isNotEmpty() && !targetList.last().text.endsWith(" ")) {
                                    val prev = targetList.removeAt(targetList.lastIndex)
                                    targetList += prev.copy(text = prev.text + " ")
                                } else if (inheritedBg) {
                                    plainBg.append(' ')
                                } else {
                                    plainLead.append(' ')
                                }
                                continue
                            }
                            if (tag == "span") {
                                val role = el.getAttribute("ttm:role").ifEmpty { el.getAttribute("role") }.lowercase()
                                if (role == "x-translation" || role == "x-roman") continue
                                val spanBg = inheritedBg || role == "x-bg"
                                val sBegin = parseTtmlTime(el.getAttribute("begin")) ?: curBegin
                                val sEnd = parseTtmlTime(el.getAttribute("end")) ?: curEnd
                                walk(el, spanBg, sBegin, sEnd)
                            } else {
                                walk(el, inheritedBg, curBegin, curEnd)
                            }
                        }
                    }
                }
            }

            walk(pEl, pBg, null, null)

            if (leadWords.any { it.startMs != pStart || it.endMs != pEnd } || bgWords.size > 1 || leadWords.size > 1) {
                anyWords = true
            }

            val cleanLeadWords = removeUnmatchedParensFromWords(leadWords)
            val cleanBgWords = stripBgBracketsFromWords(bgWords)
            val hasLead = cleanLeadWords.isNotEmpty() || plainLead.toString().trim().isNotEmpty()
            val fullText = if (cleanLeadWords.isNotEmpty()) {
                removeUnmatchedOuterParens(cleanLeadWords.joinToString("") { it.text }.trim())
            } else {
                removeUnmatchedOuterParens(plainLead.toString().replace(Regex("""\s+"""), " ").trim())
            }
            val bgText = if (cleanBgWords.isNotEmpty()) {
                stripOuterParens(cleanBgWords.joinToString("") { it.text }.trim())
            } else {
                stripOuterParens(plainBg.toString().replace(Regex("""\s+"""), " ").trim())
            }
            if (!hasLead && bgText.isEmpty()) continue

            if (hasLead && fullText.isNotEmpty()) {
                lines += LyricLine(
                    startMs = pStart,
                    endMs = pEnd,
                    text = fullText,
                    words = cleanLeadWords,
                    agent = agent,
                    isBackground = pBg,
                    backgroundText = bgText,
                    backgroundWords = cleanBgWords,
                )
            } else if (bgText.isNotEmpty()) {
                // Standalone <p ttm:role="x-bg"> row: emit as its own clean background line (matches Desktop).
                val bgStart = cleanBgWords.firstOrNull()?.startMs ?: pStart
                val bgEnd = cleanBgWords.lastOrNull()?.endMs ?: pEnd
                lines += LyricLine(
                    startMs = bgStart,
                    endMs = maxOf(bgEnd, bgStart + 1L),
                    text = bgText,
                    words = cleanBgWords,
                    agent = agent,
                    isBackground = true,
                )
            }
        }

        val sorted = assignSecondaryAgents(
            extractParenthesizedBackgroundVocals(
                lines.sortedWith(compareBy<LyricLine> { it.startMs }.thenBy { if (it.isBackground) 1 else 0 }),
            ),
            agentTypes,
        )
        return ParsedLyrics(
            lines = sorted,
            isSynced = sorted.isNotEmpty(),
            isWordSynced = anyWords,
            isOfficialTtml = anyWords && (hasAppleNs || sorted.any { it.words.size > 1 || it.backgroundWords.isNotEmpty() }),
            source = source,
            formatTag = if (anyWords) "TTML" else "LRC",
            songWriters = songWriters,
        )
    }

    private fun stripOuterParens(raw: String): String {
        var s = raw.trim()
        while (s.length >= 2) {
            val open = s.first()
            val close = s.last()
            val matchingPair = (open == '(' && close == ')') ||
                (open == '[' && close == ']') ||
                (open == '（' && close == '）')
            if (!matchingPair) break
            var depth = 0
            var wrapsAll = true
            for (i in s.indices) {
                when (s[i]) {
                    open -> depth++
                    close -> depth--
                }
                if (depth == 0 && i < s.lastIndex) {
                    wrapsAll = false
                    break
                }
            }
            if (!wrapsAll || depth != 0) break
            s = s.substring(1, s.length - 1).trim()
        }
        return s
    }

    /** Strips wrapping/stray bracket characters anywhere inside background-vocal words (matching Desktop). */
    private fun stripBgBracketsFromWords(words: List<LyricWord>): List<LyricWord> {
        if (words.isEmpty()) return words
        val out = mutableListOf<LyricWord>()
        for (w in words) {
            val trail = if (w.text.endsWith(" ")) " " else ""
            val cleaned = buildString(w.text.length) {
                for (ch in w.text.trimEnd()) {
                    if (ch != '(' && ch != ')' && ch != '[' && ch != ']' && ch != '（' && ch != '）') {
                        append(ch)
                    }
                }
            }
            if (cleaned.isNotEmpty()) {
                out += w.copy(text = cleaned + trail)
            } else if (trail.isNotEmpty() && out.isNotEmpty() && !out.last().text.endsWith(" ")) {
                val prev = out.removeAt(out.lastIndex)
                out += prev.copy(text = prev.text + " ")
            }
        }
        return out
    }

    private fun unmatchedParenIndices(text: String): Set<Int> {
        val unmatched = mutableSetOf<Int>()
        val asciiStack = ArrayDeque<Int>()
        val wideStack = ArrayDeque<Int>()
        for (i in text.indices) {
            when (text[i]) {
                '(' -> asciiStack.addLast(i)
                ')' -> if (asciiStack.isEmpty()) unmatched += i else asciiStack.removeLast()
                '（' -> wideStack.addLast(i)
                '）' -> if (wideStack.isEmpty()) unmatched += i else wideStack.removeLast()
            }
        }
        unmatched += asciiStack
        unmatched += wideStack
        return unmatched
    }

    /** Preserves all balanced parentheses while removing only unmatched stray '(' or ')'. */
    internal fun removeUnmatchedOuterParens(text: String): String {
        val drop = unmatchedParenIndices(text)
        if (drop.isEmpty()) return text
        return buildString(text.length) {
            for (i in text.indices) {
                if (i !in drop) append(text[i])
            }
        }.replace(Regex("""\s+"""), " ").trim()
    }

    private fun removeUnmatchedParensFromWords(words: List<LyricWord>): List<LyricWord> {
        if (words.isEmpty()) return words
        val joined = words.joinToString("") { it.text }
        val drop = unmatchedParenIndices(joined)
        if (drop.isEmpty()) return words
        val out = mutableListOf<LyricWord>()
        var cursor = 0
        for (w in words) {
            val cleaned = buildString(w.text.length) {
                for (j in w.text.indices) {
                    if ((cursor + j) !in drop) append(w.text[j])
                }
            }
            cursor += w.text.length
            if (cleaned.isNotEmpty()) {
                out += w.copy(text = cleaned)
            }
        }
        return out
    }

    internal fun parseTtmlFallbackRegex(xml: String, source: String = "TTML"): ParsedLyrics {
        val pRegex = Regex("""<p\b([^>]*)>(.*?)</p>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
        val spanRegex = Regex("""<span\b([^>]*)>(.*?)</span>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
        val excludedSpanRegex = Regex(
            """<span\b[^>]*\b(?:ttm:)?role="(?:x-translation|x-roman)"[^>]*>.*?</span>""",
            setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE),
        )
        val attrRegex = Regex("""([\w:-]+)="([^"]*)"""")

        val lines = mutableListOf<LyricLine>()
        var anyWords = false

        for (pm in pRegex.findAll(xml)) {
            val attrs = attrRegex.findAll(pm.groupValues[1]).associate { it.groupValues[1] to it.groupValues[2] }
            val pRole = attrs["ttm:role"].orEmpty().ifEmpty { attrs["role"].orEmpty() }.lowercase()
            if (pRole == "x-translation" || pRole == "x-roman") continue
            val pBg = pRole == "x-bg"
            val inner = pm.groupValues[2].replace(excludedSpanRegex, "")
            val pStart = parseTtmlTime(attrs["begin"].orEmpty()) ?: continue
            val pEnd = parseTtmlTime(attrs["end"].orEmpty()) ?: (pStart + 3000L)
            val agent = attrs["ttm:agent"].orEmpty().ifEmpty { attrs["agent"].orEmpty() }.trim()

            val mainWords = mutableListOf<LyricWord>()
            val bgWords = mutableListOf<LyricWord>()
            var lastIdx = 0
            for (sm in spanRegex.findAll(inner)) {
                val rawBetween = inner.substring(lastIdx, sm.range.first)
                val hasBr = Regex("""<br\s*/?>""", RegexOption.IGNORE_CASE).containsMatchIn(rawBetween)
                val between = unescapeXml(rawBetween.replace(Regex("<[^>]+>"), ""))
                val isPrettyPrintBreak = !hasBr && between.isBlank() && (between.contains('\n') || between.contains('\r'))
                if ((hasBr || (between.isNotEmpty() && !isPrettyPrintBreak)) &&
                    mainWords.isNotEmpty() && !mainWords.last().text.endsWith(" ")
                ) {
                    val prev = mainWords.removeAt(mainWords.lastIndex)
                    mainWords += prev.copy(text = prev.text + " ")
                }
                lastIdx = sm.range.last + 1

                val sAttrs = attrRegex.findAll(sm.groupValues[1]).associate { it.groupValues[1] to it.groupValues[2] }
                val role = sAttrs["ttm:role"].orEmpty().ifEmpty { sAttrs["role"].orEmpty() }.lowercase()
                if (role == "x-translation" || role == "x-roman") continue
                val rawSpan = unescapeXml(sm.groupValues[2].replace(Regex("<[^>]+>"), ""))
                if (rawSpan.isEmpty()) continue
                val ws = parseTtmlTime(sAttrs["begin"].orEmpty()) ?: pStart
                val we = parseTtmlTime(sAttrs["end"].orEmpty()) ?: (ws + 320L)
                val isBg = pBg || role == "x-bg"
                val word = LyricWord(rawSpan, ws, maxOf(we, ws + 1L), isBg)
                if (isBg) bgWords += word else mainWords += word
            }

            if (mainWords.isNotEmpty() || bgWords.isNotEmpty()) anyWords = true
            val cleanLeadWords = removeUnmatchedParensFromWords(mainWords)
            val cleanBgWords = stripBgBracketsFromWords(bgWords)
            val fullText = if (cleanLeadWords.isNotEmpty()) {
                removeUnmatchedOuterParens(cleanLeadWords.joinToString("") { it.text }.trim())
            } else {
                removeUnmatchedOuterParens(unescapeXml(inner.replace(Regex("<[^>]+>"), "")).trim())
            }
            if (fullText.isEmpty() && cleanBgWords.isEmpty()) continue
            val bgText = stripOuterParens(cleanBgWords.joinToString("") { it.text }.trim())

            if (pBg && fullText.isEmpty() && bgText.isNotEmpty()) {
                val bgStart = cleanBgWords.firstOrNull()?.startMs ?: pStart
                val bgEnd = cleanBgWords.lastOrNull()?.endMs ?: pEnd
                lines += LyricLine(
                    startMs = bgStart,
                    endMs = maxOf(bgEnd, bgStart + 1L),
                    text = bgText,
                    words = cleanBgWords,
                    agent = agent,
                    isBackground = true,
                )
            } else {
                lines += LyricLine(
                    startMs = pStart,
                    endMs = pEnd,
                    text = fullText,
                    words = cleanLeadWords,
                    agent = agent,
                    isBackground = pBg && fullText.isNotEmpty() && bgText.isEmpty(),
                    backgroundText = bgText,
                    backgroundWords = cleanBgWords,
                )
            }
        }

        val writerRegex = Regex("""<(?:songwriter|writer)\b[^>]*>(.*?)</(?:songwriter|writer)>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
        val songWriters = mutableListOf<String>()
        for (wm in writerRegex.findAll(xml)) {
            val raw = unescapeXml(wm.groupValues[1].replace(Regex("<[^>]+>"), "")).trim()
            for (part in raw.split(",", "&", ";")) {
                val clean = part.trim()
                if (clean.isNotEmpty() && !songWriters.any { it.equals(clean, ignoreCase = true) }) {
                    songWriters += clean
                }
            }
        }

        val sorted = assignSecondaryAgents(
            extractParenthesizedBackgroundVocals(
                lines.sortedWith(compareBy<LyricLine> { it.startMs }.thenBy { if (it.isBackground) 1 else 0 }),
            ),
        )
        return ParsedLyrics(
            lines = sorted,
            isSynced = sorted.isNotEmpty(),
            isWordSynced = anyWords,
            isOfficialTtml = anyWords,
            source = source,
            formatTag = "TTML",
            songWriters = songWriters,
        )
    }

    private fun parseLrc(text: String, source: String): ParsedLyrics {
        val syncedLines = mutableListOf<LyricLine>()
        val plainLines = mutableListOf<String>()
        var anyWordTiming = false

        for (rawLine in text.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty() || metaTagRegex.matches(line)) continue

            val matches = lineTimeRegex.findAll(line).toList()
            if (matches.isEmpty()) {
                if (isUsableLyricLineText(line)) plainLines += line
                continue
            }

            val body = line.substring(matches.last().range.last + 1).trim()
            val wordMatches = wordTimeRegex.findAll(body).toList()
            val cleanText = if (wordMatches.isNotEmpty()) {
                wordMatches.joinToString("") { it.groupValues[4] }.trim()
            } else {
                body
            }
            if (!isUsableLyricLineText(cleanText)) continue

            for (m in matches) {
                val startMs = toMillis(m.groupValues[1], m.groupValues[2], m.groupValues[3])
                val words = if (wordMatches.isNotEmpty()) {
                    anyWordTiming = true
                    wordMatches.mapIndexed { idx, wm ->
                        val ws = toMillis(wm.groupValues[1], wm.groupValues[2], wm.groupValues[3])
                        val we = if (idx + 1 < wordMatches.size) {
                            toMillis(
                                wordMatches[idx + 1].groupValues[1],
                                wordMatches[idx + 1].groupValues[2],
                                wordMatches[idx + 1].groupValues[3],
                            )
                        } else {
                            ws + 600L
                        }
                        LyricWord(wm.groupValues[4], ws, maxOf(we, ws + 1L))
                    }
                } else {
                    emptyList()
                }
                syncedLines += LyricLine(startMs = startMs, text = cleanText, words = words)
            }
        }

        if (syncedLines.isNotEmpty()) {
            val sorted = syncedLines.sortedBy { it.startMs }.toMutableList()
            for (i in sorted.indices) {
                if (sorted[i].endMs <= 0L) {
                    val nextStart = sorted.getOrNull(i + 1)?.startMs ?: (sorted[i].startMs + 4_500L)
                    sorted[i] = sorted[i].copy(endMs = maxOf(sorted[i].startMs + 500L, nextStart))
                }
            }
            val finalized = extractParenthesizedBackgroundVocals(sorted)
            return ParsedLyrics(
                finalized,
                isSynced = true,
                isWordSynced = anyWordTiming,
                source = source,
                formatTag = if (anyWordTiming) "Word" else "LRC",
            )
        }

        return ParsedLyrics(
            lines = plainLines.map { LyricLine(startMs = 0L, text = it) },
            isSynced = false,
            isWordSynced = false,
            source = source,
            formatTag = "Text",
        )
    }

    /**
     * Extracts trailing or standalone parenthesized backing vocals from parsed lines.
     * parenthesized backing vocal extraction so "(let me hear you)" & "(Ooh-woah-oh)" render as sub-lyrics.
     */
    private fun extractParenthesizedBackgroundVocals(lines: List<LyricLine>): List<LyricLine> {
        fun isMetaTag(inner: String): Boolean {
            val lo = inner.trim().lowercase()
            return lo in setOf("instrumental", "intro", "outro", "verse", "chorus", "bridge", "solo", "interlude", "music", "break")
        }
        fun stripBrackets(words: List<LyricWord>, bg: Boolean): List<LyricWord> =
            stripBgBracketsFromWords(words).map { it.copy(isBackground = bg) }

        return lines.map { line ->
            if (line.backgroundText.isNotEmpty() || line.backgroundWords.isNotEmpty()) return@map line
            val t = line.text.trim()
            if (t.isEmpty()) return@map line

            // Case 1: Standalone full-line backing vocal e.g. "(Ooh-woah-oh)"
            if ((t.startsWith("(") && t.endsWith(")")) || (t.startsWith("（") && t.endsWith("）"))) {
                val inner = stripOuterParens(t)
                if (inner.length < t.length && inner.any { it.isLetterOrDigit() } && !isMetaTag(inner)) {
                    return@map line.copy(
                        text = inner,
                        isBackground = true,
                        words = stripBrackets(line.words, bg = true),
                    )
                }
            }

            // Case 2: Trailing balanced parenthesized backing phrase e.g. "Yeah, yeah, yeah (let me hear you)"
            val closeCh = when {
                t.endsWith(")") -> ')'
                t.endsWith("）") -> '）'
                else -> return@map line
            }
            val openCh = if (closeCh == ')') '(' else '（'
            var depth = 0
            var openPos = -1
            for (i in t.length - 1 downTo 0) {
                when (t[i]) {
                    closeCh -> depth++
                    openCh -> {
                        depth--
                        if (depth == 0) {
                            openPos = i
                            break
                        }
                    }
                }
            }
            if (openPos <= 0) return@map line

            val lead = t.substring(0, openPos).trim()
            val backingClean = stripOuterParens(t.substring(openPos))
            if (lead.isEmpty() || backingClean.isEmpty() || !backingClean.any { it.isLetterOrDigit() } || isMetaTag(backingClean)) {
                return@map line
            }

            if (line.words.isNotEmpty()) {
                val leadWords = mutableListOf<LyricWord>()
                val bgWords = mutableListOf<LyricWord>()
                var searchFrom = 0
                var enteredBracket = false
                var matchedAll = true
                for (w in line.words) {
                    val tw = w.text.trim()
                    if (tw.isEmpty()) continue
                    val pos = t.indexOf(tw, searchFrom)
                    if (pos < 0) {
                        matchedAll = false
                        break
                    }
                    searchFrom = pos + tw.length
                    if (pos >= openPos || tw.startsWith(openCh)) enteredBracket = true
                    if (enteredBracket) bgWords += w else leadWords += w
                }
                if (matchedAll && leadWords.isNotEmpty() && bgWords.isNotEmpty()) {
                    val cleanLead = stripBrackets(leadWords, bg = false)
                    val cleanBg = stripBrackets(bgWords, bg = true)
                    if (cleanLead.isNotEmpty() && cleanBg.isNotEmpty()) {
                        return@map line.copy(
                            text = lead,
                            words = cleanLead,
                            backgroundText = backingClean,
                            backgroundWords = cleanBg,
                            endMs = maxOf(line.endMs, cleanBg.last().endMs),
                        )
                    }
                }
                val fallbackLead = if (leadWords.isNotEmpty()) stripBrackets(leadWords, bg = false) else line.words
                return@map line.copy(
                    text = lead,
                    words = fallbackLead,
                    backgroundText = backingClean,
                )
            }
            line.copy(text = lead, backgroundText = backingClean)
        }
    }

    /**
     * Assigns secondary duet alignment flags across distinct vocal agents.
     * v2-opens-first, and 85%+ solo-mistagged mirror back to left).
     */
    private fun assignSecondaryAgents(
        lines: List<LyricLine>,
        agentTypes: Map<String, String> = emptyMap(),
    ): List<LyricLine> {
        var firstPersonAgent = ""
        var placed = 0
        var rightCount = 0
        val mapped = lines.map { line ->
            if (line.agent.isEmpty()) return@map line
            val key = line.agent.lowercase()
            val type = agentTypes[key] ?: when {
                key == "v1000" || key.contains("group") -> "group"
                key == "v2000" || key == "v2" || key.endsWith("2") -> "other"
                else -> "person"
            }
            if (type == "group") {
                placed++
                return@map line.copy(isDuetRight = false)
            }
            val isRight = if (type == "other" || key == "v2000") {
                true
            } else {
                if (firstPersonAgent.isEmpty()) firstPersonAgent = line.agent
                !line.agent.equals(firstPersonAgent, ignoreCase = true)
            }
            placed++
            if (isRight) rightCount++
            line.copy(isDuetRight = isRight)
        }
        if (placed >= 3 && rightCount * 100 >= placed * 85) {
            return mapped.map { line ->
                if (line.agent.isEmpty()) line else line.copy(isDuetRight = !line.isDuetRight)
            }
        }
        return mapped
    }

    fun activeLineIndex(lyrics: ParsedLyrics?, positionMs: Long): Int {
        if (lyrics == null || !lyrics.isSynced || lyrics.lines.isEmpty()) return -1
        var active = -1
        for (i in lyrics.lines.indices) {
            if (lyrics.lines[i].startMs <= positionMs) active = i else break
        }
        return active
    }

    private fun parseTtmlTime(raw: String): Long? {
        val s = raw.trim()
        if (s.isEmpty()) return null
        if (s.endsWith("s")) {
            return (s.removeSuffix("s").toDoubleOrNull() ?: return null).times(1000.0).toLong()
        }
        val parts = s.split(':')
        return when (parts.size) {
            3 -> {
                val h = parts[0].toLongOrNull() ?: return null
                val m = parts[1].toLongOrNull() ?: return null
                val sec = parts[2].toDoubleOrNull() ?: return null
                h * 3_600_000L + m * 60_000L + (sec * 1000.0).toLong()
            }
            2 -> {
                val m = parts[0].toLongOrNull() ?: return null
                val sec = parts[1].toDoubleOrNull() ?: return null
                m * 60_000L + (sec * 1000.0).toLong()
            }
            else -> (s.toDoubleOrNull() ?: return null).times(1000.0).toLong()
        }
    }

    private fun unescapeXml(s: String): String = s
        .replace("&amp;", "&")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&apos;", "'")
        .replace("&#39;", "'")

    private fun toMillis(minStr: String, secStr: String, fracStr: String): Long {
        val mins = minStr.toLongOrNull() ?: 0L
        val secs = secStr.toLongOrNull() ?: 0L
        val fracMs = when (fracStr.length) {
            0 -> 0L
            1 -> (fracStr.toLongOrNull() ?: 0L) * 100L
            2 -> (fracStr.toLongOrNull() ?: 0L) * 10L
            else -> fracStr.take(3).toLongOrNull() ?: 0L
        }
        return (mins * 60_000L) + (secs * 1_000L) + fracMs
    }
}
