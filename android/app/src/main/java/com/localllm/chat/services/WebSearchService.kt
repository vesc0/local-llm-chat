package com.localllm.chat.services

import com.localllm.chat.models.AppJson
import com.localllm.chat.models.AppSettings
import com.localllm.chat.models.WebSearchProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.URLDecoder
import java.util.concurrent.TimeUnit

/** Handles web search across multiple providers and clean webpage text extraction. */
object WebSearchService {
    data class SearchResult(val title: String, val url: String, val snippet: String)

    private val client = httpClient.newBuilder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    private const val USER_AGENT =
        "Mozilla/5.0 (Linux; Android 15; Pixel 9) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

    suspend fun search(query: String, settings: AppSettings): String = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return@withContext "Empty search query."

        val results = when (settings.webSearchProvider) {
            WebSearchProvider.DuckDuckGo -> searchDuckDuckGo(trimmed)
            WebSearchProvider.SearXNG -> searchSearXNG(trimmed, settings.searxngUrl)
            WebSearchProvider.Tavily -> searchTavily(trimmed, settings.webSearchApiKey)
            WebSearchProvider.Brave -> searchBrave(trimmed, settings.webSearchApiKey)
        }

        if (results.isEmpty()) return@withContext "No web search results found for \"$trimmed\"."

        results.take(5).mapIndexed { index, item ->
            val snippet = if (item.snippet.isEmpty()) "" else "\n${item.snippet}"
            "${index + 1}. ${item.title}\nURL: ${item.url}$snippet"
        }.joinToString("\n\n")
    }

    private fun searchDuckDuckGo(query: String): List<SearchResult> {
        val url = "https://html.duckduckgo.com/html/".toHttpUrlOrNull()!!
            .newBuilder()
            .addQueryParameter("q", query)
            .build()
        val request = Request.Builder().url(url).header("User-Agent", USER_AGENT).build()
        val html = client.newCall(request).execute().use { response ->
            check(response.isSuccessful) { "Request failed with HTTP ${response.code}" }
            response.body.string()
        }
        return parseDuckDuckGoHtml(html)
    }

    fun parseDuckDuckGoHtml(html: String): List<SearchResult> {
        val linkRegex = Regex("""<a[^>]*class="result__a"[^>]*href="([^"]+)"[^>]*>([\s\S]*?)</a>""", RegexOption.IGNORE_CASE)
        val snippetRegex = Regex("""<a[^>]*class="result__snippet"[^>]*>([\s\S]*?)</a>""", RegexOption.IGNORE_CASE)

        val links = linkRegex.findAll(html).take(6).toList()
        val snippets = snippetRegex.findAll(html).toList()

        return links.mapIndexedNotNull { i, match ->
            val rawHref = decodeHtmlEntities(match.groupValues[1])
            val url = unwrapDuckDuckGoUrl(rawHref)
            val title = cleanHtmlFragment(match.groupValues[2])
            val snippet = snippets.getOrNull(i)?.let { cleanHtmlFragment(it.groupValues[1]) }.orEmpty()
            if (title.isNotEmpty() && url.isNotEmpty()) SearchResult(title, url, snippet) else null
        }
    }

    private fun unwrapDuckDuckGoUrl(href: String): String {
        val normalized = if (href.startsWith("//")) "https:$href" else href
        val parsed = normalized.toHttpUrlOrNull() ?: return normalized
        val uddg = parsed.queryParameter("uddg") ?: return normalized
        return runCatching { URLDecoder.decode(uddg, "UTF-8") }.getOrDefault(uddg)
    }

    private fun searchSearXNG(query: String, baseUrl: String): List<SearchResult> {
        val base = baseUrl.trim().trimEnd('/')
        if (base.isEmpty()) error("Set your SearXNG server URL in Settings › Tools & Instructions.")
        val url = "$base/search".toHttpUrlOrNull()
            ?.newBuilder()
            ?.addQueryParameter("q", query)
            ?.addQueryParameter("format", "json")
            ?.build()
            ?: error("Invalid SearXNG URL: $baseUrl")

        val request = Request.Builder().url(url).build()
        val body = client.newCall(request).execute().use { response ->
            check(response.isSuccessful) { "Request failed with HTTP ${response.code}" }
            response.body.string()
        }
        val payload = AppJson.decodeFromString<SearxPayload>(body)
        return payload.results.take(5).mapNotNull { item ->
            val title = item.title ?: return@mapNotNull null
            val itemUrl = item.url ?: return@mapNotNull null
            SearchResult(title, itemUrl, item.content.orEmpty())
        }
    }

    private fun searchTavily(query: String, apiKey: String): List<SearchResult> {
        val key = apiKey.trim()
        if (key.isEmpty()) error("Enter your Tavily API key in Settings › Tools & Instructions.")
        val json = buildJsonObject {
            put("api_key", key)
            put("query", query)
            put("max_results", 5)
        }.toString()
        val request = Request.Builder()
            .url("https://api.tavily.com/search")
            .post(json.toRequestBody("application/json".toMediaType()))
            .build()
        val body = client.newCall(request).execute().use { response ->
            check(response.isSuccessful) { "Request failed with HTTP ${response.code}" }
            response.body.string()
        }
        val payload = AppJson.decodeFromString<SearxPayload>(body)
        return payload.results.mapNotNull { item ->
            val title = item.title ?: return@mapNotNull null
            val itemUrl = item.url ?: return@mapNotNull null
            SearchResult(title, itemUrl, item.content.orEmpty())
        }
    }

    private fun searchBrave(query: String, apiKey: String): List<SearchResult> {
        val key = apiKey.trim()
        if (key.isEmpty()) error("Enter your Brave Search API key in Settings › Tools & Instructions.")
        val url = "https://api.search.brave.com/res/v1/web/search".toHttpUrlOrNull()!!
            .newBuilder()
            .addQueryParameter("q", query)
            .addQueryParameter("count", "5")
            .build()
        val request = Request.Builder()
            .url(url)
            .header("X-Subscription-Token", key)
            .header("Accept", "application/json")
            .build()
        val body = client.newCall(request).execute().use { response ->
            check(response.isSuccessful) { "Request failed with HTTP ${response.code}" }
            response.body.string()
        }
        val payload = AppJson.decodeFromString<BravePayload>(body)
        return payload.web?.results.orEmpty().mapNotNull { item ->
            val title = item.title ?: return@mapNotNull null
            val itemUrl = item.url ?: return@mapNotNull null
            SearchResult(title, itemUrl, cleanHtmlFragment(item.description.orEmpty()))
        }
    }

    suspend fun fetchWebpage(urlString: String, maxChars: Int = 4500): String = withContext(Dispatchers.IO) {
        var trimmed = urlString.trim()
        if (trimmed.isNotEmpty() && "://" !in trimmed) trimmed = "https://$trimmed"
        val url = trimmed.toHttpUrlOrNull() ?: error("Invalid URL: $urlString")
        if (url.scheme != "http" && url.scheme != "https") error("Invalid URL: $urlString")

        val request = Request.Builder().url(url).header("User-Agent", USER_AGENT).build()
        val raw = client.newCall(request).execute().use { response ->
            check(response.isSuccessful) { "Request failed with HTTP ${response.code}" }
            response.body.string()
        }
        val text = extractReadableText(raw)
        if (text.isEmpty()) return@withContext "The page at $trimmed contained no readable text."
        if (text.length > maxChars) text.take(maxChars) + "\n\n[Truncated]" else text
    }

    fun extractReadableText(html: String): String {
        val title = firstTagInnerText(html, "title")
        val focused = listOf("main", "article")
            .firstNotNullOfOrNull { tag ->
                firstTagInnerHtml(html, tag)?.let(::stripAndNormalize)?.takeIf { it.length >= 200 }
            }
            ?: stripAndNormalize(html)

        return if (!title.isNullOrEmpty() && !focused.startsWith(title)) "$title\n\n$focused" else focused
    }

    private fun stripAndNormalize(html: String): String {
        var cleaned = html
        val stripBlocks = listOf(
            Regex("""<script\b[^>]*>[\s\S]*?</script>""", RegexOption.IGNORE_CASE),
            Regex("""<style\b[^>]*>[\s\S]*?</style>""", RegexOption.IGNORE_CASE),
            Regex("""<noscript\b[^>]*>[\s\S]*?</noscript>""", RegexOption.IGNORE_CASE),
            Regex("""<svg\b[^>]*>[\s\S]*?</svg>""", RegexOption.IGNORE_CASE),
            Regex("""<nav\b[^>]*>[\s\S]*?</nav>""", RegexOption.IGNORE_CASE),
            Regex("""<header\b[^>]*>[\s\S]*?</header>""", RegexOption.IGNORE_CASE),
            Regex("""<footer\b[^>]*>[\s\S]*?</footer>""", RegexOption.IGNORE_CASE),
            Regex("""<aside\b[^>]*>[\s\S]*?</aside>""", RegexOption.IGNORE_CASE),
            Regex("""<form\b[^>]*>[\s\S]*?</form>""", RegexOption.IGNORE_CASE),
            Regex("""<select\b[^>]*>[\s\S]*?</select>""", RegexOption.IGNORE_CASE),
            Regex("""<!--[\s\S]*?-->"""),
        )
        for (regex in stripBlocks) cleaned = regex.replace(cleaned, " ")
        cleaned = Regex("""</?(?:p|div|br|li|h[1-6]|tr|section|article)\b[^>]*>""", RegexOption.IGNORE_CASE)
            .replace(cleaned, "\n")
        cleaned = Regex("""<[^>]+>""").replace(cleaned, " ")
        cleaned = decodeHtmlEntities(cleaned)
        return cleaned.lines()
            .map { it.replace(Regex("""[ \t]+"""), " ").trim() }
            .filter { it.isNotEmpty() }
            .joinToString("\n")
    }

    private fun firstTagInnerHtml(html: String, tag: String): String? =
        Regex("""<$tag\b[^>]*>([\s\S]*?)</$tag>""", RegexOption.IGNORE_CASE)
            .find(html)
            ?.groupValues
            ?.getOrNull(1)

    private fun firstTagInnerText(html: String, tag: String): String? =
        firstTagInnerHtml(html, tag)?.let(::cleanHtmlFragment)?.takeIf { it.isNotEmpty() }

    private fun cleanHtmlFragment(html: String): String =
        decodeHtmlEntities(Regex("""<[^>]+>""").replace(html, ""))
            .replace(Regex("""\s+"""), " ")
            .trim()

    fun decodeHtmlEntities(text: String): String {
        val named = text
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&apos;", "'")
            .replace("&nbsp;", " ")
            .replace("&deg;", "°")
            .replace("&middot;", "·")
            .replace("&copy;", "©")
            .replace("&reg;", "®")
            .replace("&trade;", "™")
            .replace("&ndash;", "–")
            .replace("&mdash;", "—")
            .replace("&hellip;", "…")
            .replace("&lsquo;", "‘")
            .replace("&rsquo;", "’")
            .replace("&ldquo;", "“")
            .replace("&rdquo;", "”")

        return Regex("""&#(x[0-9a-fA-F]+|\d+);""").replace(named) { match ->
            val token = match.groupValues[1]
            val codePoint = if (token.startsWith("x", ignoreCase = true)) {
                token.drop(1).toIntOrNull(16)
            } else {
                token.toIntOrNull(10)
            }
            if (codePoint != null && Character.isValidCodePoint(codePoint)) {
                String(Character.toChars(codePoint))
            } else {
                match.value
            }
        }
    }

    @Serializable
    private data class SearxPayload(val results: List<SearxItem> = emptyList())

    @Serializable
    private data class SearxItem(val title: String? = null, val url: String? = null, val content: String? = null)

    @Serializable
    private data class BravePayload(val web: BraveWeb? = null)

    @Serializable
    private data class BraveWeb(val results: List<BraveItem> = emptyList())

    @Serializable
    private data class BraveItem(val title: String? = null, val url: String? = null, val description: String? = null)
}
