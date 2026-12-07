package com.kodos.tablet

/** Validated Android actions. Anything not representable here cannot be executed. */
sealed class Action {
    data class OpenApp(val name: String) : Action()
    data object Describe : Action()
    data class Tap(val label: String) : Action()
    data class TypeText(val text: String) : Action()
    data class Scroll(val direction: String) : Action()
    data object Back : Action()
    data object Home : Action()
    data class OpenUrl(val url: String) : Action()
    data class YouTube(val query: String) : Action()
    data class Email(val to: String, val subject: String, val body: String) : Action()
    data object Screenshot : Action()
    data object Stop : Action()
    data class Unknown(val raw: String) : Action()
}

object CommandParser {
    private val sensitive = Regex("\\b(send|submit|pay|buy|purchase|delete|confirm|transfer|order)\\b", RegexOption.IGNORE_CASE)

    fun isSensitiveLabel(label: String) = sensitive.containsMatchIn(label)

    fun parse(input: String): List<Action> {
        var t = input.trim().replace(Regex("^(hey |ok |okay )?kodos[,.:]?\\s*", RegexOption.IGNORE_CASE), "").trim().trimEnd('.', '!')
        val l = t.lowercase()
        if (l.isEmpty()) return listOf(Action.Unknown(input))

        if (l in setOf("stop", "cancel", "halt", "abort", "stop everything")) return listOf(Action.Stop)
        if (Regex("(what.?s|what is) (on )?(the |my )?screen|describe|what do you see|read (the |my )?screen|what.?s here").containsMatchIn(l))
            return listOf(Action.Describe)
        if (Regex("(take|capture) a? ?screenshot").containsMatchIn(l)) return listOf(Action.Screenshot)

        Regex("(?:compose|draft|write|create)(?: me)?(?: an?)?(?: test)? e-?mail(?: draft)?(.*)", RegexOption.IGNORE_CASE).matchEntire(t)?.let { m ->
            val rest = m.groupValues[1]
            val to = Regex("to\\s+(\\S+@\\S+)", RegexOption.IGNORE_CASE).find(rest)?.groupValues?.get(1) ?: ""
            val subject = Regex("subject\\s+(.+?)(?=\\s+(?:body|saying|message)\\s+|$)", RegexOption.IGNORE_CASE).find(rest)?.groupValues?.get(1)?.trim() ?: "KODOS test"
            val body = Regex("(?:body|saying|message)\\s+(.+)$", RegexOption.IGNORE_CASE).find(rest)?.groupValues?.get(1)?.trim() ?: "This is a draft created by KODOS Tablet."
            return listOf(Action.Email(to, subject, body))
        }

        if (l.contains("youtube") && Regex("search|play|find|watch").containsMatchIn(l)) {
            val q = Regex("(?:search|play|find|watch)(?: on)?(?: youtube)?(?: for)?\\s+(.+)$", RegexOption.IGNORE_CASE).find(t)?.groupValues?.get(1)
                ?.replace(Regex("\\s+(on|in) youtube$", RegexOption.IGNORE_CASE), "")?.trim()
            if (!q.isNullOrBlank()) return listOf(Action.YouTube(q))
        }

        Regex("(?:open chrome and |chrome )?(?:go to|navigate to|browse to|visit|open website)\\s+(\\S+)", RegexOption.IGNORE_CASE).find(t)?.let {
            return listOf(Action.OpenUrl(normalizeUrl(it.groupValues[1])))
        }
        if (Regex("^(open|launch|start)\\s+\\S+\\.[a-z]{2,}(/\\S*)?$").matches(l))
            return listOf(Action.OpenUrl(normalizeUrl(l.substringAfter(' ').trim())))

        Regex("^(?:scroll|swipe)\\s+(up|down|left|right)$").find(l)?.let { return listOf(Action.Scroll(it.groupValues[1])) }
        if (l in setOf("back", "go back", "navigate back", "press back")) return listOf(Action.Back)
        if (l in setOf("home", "go home", "go to home", "home screen", "return home")) return listOf(Action.Home)

        Regex("^(?:tap|click|press|select)(?: on)?\\s+(.+)$", RegexOption.IGNORE_CASE).find(t)?.let {
            return listOf(Action.Tap(it.groupValues[1].trim().trim('"', '\'')))
        }
        Regex("^(?:type|enter|write)\\s+(.+)$", RegexOption.IGNORE_CASE).find(t)?.let {
            return listOf(Action.TypeText(it.groupValues[1].trim().trim('"')))
        }
        Regex("^(?:open|launch|start|run)\\s+(?:the\\s+)?(.+?)(?:\\s+app)?$", RegexOption.IGNORE_CASE).find(t)?.let {
            return listOf(Action.OpenApp(it.groupValues[1].trim()))
        }
        return listOf(Action.Unknown(input))
    }

    fun normalizeUrl(u: String): String {
        val s = u.trim().trimEnd('.', ',')
        return if (s.startsWith("http://") || s.startsWith("https://")) s else "https://$s"
    }
}
