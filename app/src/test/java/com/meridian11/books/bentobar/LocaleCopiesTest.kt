package com.meridian11.books.bentobar

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The text files. US English is the default (`values/`); `values-en-rGB` holds only the strings
 * whose British spelling differs, and the other Commonwealth variants are copies of it. There is
 * one file per feature beside the shared `strings.xml`, so that work on one feature never touches
 * another's text; this keeps all of them from drifting, file by file.
 */
class LocaleCopiesTest {
    private val res = File("src/main/res")
    private val copies = listOf("AU", "NZ", "IE", "IN", "ZA")
    private val name = Regex("""<(string|plurals|string-array)\s[^>]*name="([^"]+)"""")

    /** The string files of a folder (`strings.xml`, `strings_weather.xml`, …), by name. */
    private fun files(dir: String): Map<String, File> =
        File(res, dir).listFiles { f -> f.isFile && f.name.startsWith("strings") && f.name.endsWith(".xml") }.orEmpty().associateBy { it.name }

    /** A file's entries as written, without indentation, blank lines or comments. */
    private fun entries(f: File): List<String> = f.readText().replace(Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL), "")
        .lines().map { it.trim() }.filter { it.isNotEmpty() }

    private fun names(f: File): List<String> = name.findAll(f.readText()).map { it.groupValues[2] }.toList()

    /** Names with their kind ("string/app_name", "plurals/common_hours"): a string and a plural may share a name. */
    private fun kinds(f: File): List<String> = name.findAll(f.readText()).map { it.groupValues[1] + "/" + it.groupValues[2] }.toList()

    @Test fun copiesMatchBritish() {
        val gb = files("values-en-rGB")
        assertTrue("en-GB has no strings", gb.isNotEmpty() && names(gb.getValue("strings.xml")).isNotEmpty())
        for (r in copies) {
            val copy = files("values-en-r$r")
            assertEquals("values-en-r$r doesn't have the files en-GB has", gb.keys, copy.keys)
            for ((file, british) in gb) assertEquals("values-en-r$r/$file differs from en-GB", entries(british), entries(copy.getValue(file)))
        }
    }

    @Test fun everyBritishKeyExistsInTheDefaultFileOfTheSameName() {
        val default = files("values")
        for ((file, british) in files("values-en-rGB")) {
            val us = default[file]
            assertTrue("values/$file is missing, but values-en-rGB/$file exists", us != null)
            val known = names(us!!).toSet()
            names(british).forEach { assertTrue("$it is in values-en-rGB/$file but not in values/$file", it in known) }
            assertTrue("values-en-rGB/$file is empty: delete it and its copies", names(british).isNotEmpty())
        }
    }

    @Test fun aBritishStringDiffersFromTheDefault() {
        // A British entry that says the same as the default is noise, and hides a later change of the default.
        val default = files("values")
        for ((file, british) in files("values-en-rGB")) {
            val us = entries(default.getValue(file)).toSet()
            entries(british).filter { it.startsWith("<string ") }.forEach { assertTrue("$it in values-en-rGB/$file is the default's own text", it !in us) }
        }
    }

    /** What British English changes: the rest of a text is the default's, word for word. */
    private fun american(british: String): String = listOf(
        "colour" to "color", "Colour" to "Color", "favourite" to "favorite", "behaviour" to "behavior", "Centred" to "Centered", "centred" to "centered",
        "centre" to "center", "Centre" to "Center",
        "organise" to "organize", "kilometre" to "kilometer", "greyed" to "grayed", "grey" to "gray", "cancelled" to "canceled", "Cancelled" to "Canceled",
        "Summarise" to "Summarize", "summarise" to "summarize", "turn round" to "turn around",
    ).fold(british) { text, (gb, us) -> text.replace(gb, us) }

    private val textOf = Regex("""<string name="([^"]+)"[^>]*>(.*)</string>""")

    /**
     * Each British text is the default's after the spelling map. Editing a line in `values/` (the privacy text, say) must not pass every
     * test while British-English users keep the old wording in six places.
     */
    @Test fun aBritishTextIsTheDefaultInBritishSpelling() {
        val default = files("values")
        for ((file, british) in files("values-en-rGB")) {
            val us = textOf.findAll(default.getValue(file).readText()).associate { it.groupValues[1] to it.groupValues[2] }
            for (m in textOf.findAll(british.readText())) {
                val (_, name, text) = m.groupValues
                assertEquals("values-en-rGB/$file $name: the British text and the default's differ by more than spelling", us[name], american(text))
            }
        }
    }

    @Test fun aFeaturesFileHoldsOnlyThatFeaturesNames() {
        // strings_weather.xml: weather_…, item_weather_… and trigger_weather…; so two features can never pick the same name.
        for ((file, f) in files("values")) {
            if (file == "strings.xml") continue
            val feature = file.removePrefix("strings_").removeSuffix(".xml")
            assertTrue("$file: a feature's name is lower-case letters", feature.matches(Regex("[a-z]+")))
            names(f).forEach {
                assertTrue("$it in $file should start with ${feature}_, item_${feature}_ or trigger_$feature",
                    it.startsWith("${feature}_") || it.startsWith("item_${feature}_") || it.startsWith("trigger_$feature"))
            }
        }
    }

    @Test fun noNameIsDefinedTwice() {
        val seen = HashMap<String, String>()
        for ((file, f) in files("values")) kinds(f).forEach { n ->
            val other = seen.put(n, file)
            assertTrue("$n is in $other and in $file", other == null)
        }
    }

    @Test fun everyItemTypeHasItsTitleAndItsLineForTheCatalog() {
        // Derived from the registry, so that a new type is checked by being registered: its title and its line are in its own
        // file, as the newer types' are. The older types keep theirs in the shared file (some of them have a file of their own
        // for what came later: cpu, clock, sound), and no type joins them there.
        val own = files("values")
        val types = com.meridian11.books.bentobar.items.Items.all.map { it.type }
        val older = setOf("network", "cpu", "memory", "battery", "storage", "clock", "calendar", "event", "timer", "countdown",
            "caffeine", "sound", "tools", "app", "folder", "text", "spacer",
            "cloud_clipboard", "remote_keyboard", "ai_antigravity", "ai_codex", "ai_grok", "ai_grok_bot", "ai_usage")
        for (type in types) {
            val file = if (type in older) "strings.xml" else "strings_$type.xml"
            val f = own[file]
            assertTrue("values/$file is missing", f != null)
            val known = names(f!!)
            for (n in listOf("item_${type}_title", "item_${type}_desc")) assertTrue("$n is missing from $file", n in known)
        }
        // The types that brought their own file before the registry was asked: they still have it.
        for (type in listOf("media", "devices", "heat", "weather", "flight", "stocks", "displays", "air", "fx"))
            assertTrue("$type is not registered, or has lost its file", type in types && own["strings_$type.xml"] != null)
    }

    @Test fun simplifiedChineseMatchesEveryDefaultFileAndKey() {
        val default = files("values")
        val zh = files("values-zh-rCN")
        assertEquals("values-zh-rCN must have the exact same strings*.xml files as values", default.keys, zh.keys)
        for ((file, enFile) in default) {
            val zhFile = zh.getValue(file)
            assertEquals("values-zh-rCN/$file keys differ from values/$file", kinds(enFile).toSet(), kinds(zhFile).toSet())
        }
    }

    @Test fun simplifiedChinesePluralsUseOnlyOtherQuantity() {
        val dbf = javax.xml.parsers.DocumentBuilderFactory.newInstance()
        for ((file, zhFile) in files("values-zh-rCN")) {
            val raw = zhFile.readText()
            assertTrue("values-zh-rCN/$file must not contain tools:locale", !raw.contains("tools:locale"))
            val doc = dbf.newDocumentBuilder().parse(zhFile)
            val plurals = doc.getElementsByTagName("plurals")
            for (i in 0 until plurals.length) {
                val el = plurals.item(i) as org.w3c.dom.Element
                val pluralName = el.getAttribute("name")
                val items = el.getElementsByTagName("item")
                val quantities = (0 until items.length).map { (items.item(it) as org.w3c.dom.Element).getAttribute("quantity") }
                assertEquals("values-zh-rCN/$file plurals/$pluralName must define only quantity=other", listOf("other"), quantities)
            }
        }
    }

    @Test fun simplifiedChinesePreservesFormatPlaceholders() {
        val dbf = javax.xml.parsers.DocumentBuilderFactory.newInstance()
        val fmt = Regex("""%(?:[0-9]+\$)?[-#+ 0,(]*(?:\d+)?(?:\.\d+)?[a-zA-Z%]""")
        fun extract(file: File): Map<String, Pair<Boolean, List<String>>> {
            val doc = dbf.newDocumentBuilder().parse(file)
            val out = LinkedHashMap<String, Pair<Boolean, List<String>>>()
            val root = doc.documentElement
            val nodes = root.childNodes
            for (i in 0 until nodes.length) {
                val node = nodes.item(i) as? org.w3c.dom.Element ?: continue
                val key = node.getAttribute("name")
                when (node.tagName) {
                    "string" -> {
                        val formatted = node.getAttribute("formatted") != "false"
                        val specs = fmt.findAll(node.textContent).map { it.value }.sorted().toList()
                        out["string/$key"] = formatted to specs
                    }
                    "plurals" -> {
                        val items = node.getElementsByTagName("item")
                        var otherText = ""
                        for (j in 0 until items.length) {
                            val item = items.item(j) as org.w3c.dom.Element
                            if (item.getAttribute("quantity") == "other") otherText = item.textContent
                        }
                        val specs = fmt.findAll(otherText).map { it.value }.sorted().toList()
                        out["plurals/$key"] = true to specs
                    }
                    "string-array" -> {
                        val items = node.getElementsByTagName("item")
                        out["string-array/$key"] = true to listOf(items.length.toString())
                    }
                }
            }
            return out
        }
        val zh = files("values-zh-rCN")
        for ((file, enFile) in files("values")) {
            val enMap = extract(enFile)
            val zhMap = extract(zh.getValue(file))
            assertEquals("Parsed entry mismatch in $file", enMap.keys, zhMap.keys)
            for ((entry, pair) in enMap) {
                val (formatted, enSpecs) = pair
                if (!formatted) continue
                val (_, zhSpecs) = zhMap.getValue(entry)
                assertEquals("Placeholder mismatch in values-zh-rCN/$file $entry", enSpecs, zhSpecs)
            }
        }
    }

    @Test fun defaultValuesContainNoChinese() {
        val dbf = javax.xml.parsers.DocumentBuilderFactory.newInstance()
        val han = Regex("""[\u4e00-\u9fff\u3400-\u4dbf]""")
        for ((file, enFile) in files("values")) {
            val doc = dbf.newDocumentBuilder().parse(enFile)
            val nodes = doc.documentElement.childNodes
            for (i in 0 until nodes.length) {
                val node = nodes.item(i) as? org.w3c.dom.Element ?: continue
                val key = node.getAttribute("name")
                if (file == "strings.xml" && key == "look_language_zh") continue
                val text = node.textContent
                assertTrue("values/$file $key contains Han characters: $text", !han.containsMatchIn(text))
            }
        }
    }
}
