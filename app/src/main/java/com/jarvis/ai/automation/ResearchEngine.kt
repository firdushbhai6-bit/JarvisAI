package com.jarvis.ai.automation

import com.jarvis.ai.data.db.JarvisDao
import com.jarvis.ai.data.db.ResearchReportEntity
import com.jarvis.ai.data.security.SecureConfigStore
import com.jarvis.ai.gemini.GeminiClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.jsoup.Jsoup
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

data class WebSearchResult(
    val title: String,
    val url: String,
    val snippet: String
)

class ResearchEngine(
    private val geminiClient: GeminiClient,
    private val configStore: SecureConfigStore,
    private val dao: JarvisDao,
    private val personaProvider: () -> com.jarvis.ai.persona.PersonaId =
        { com.jarvis.ai.persona.PersonaId.JARVIS }
) {
    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    suspend fun searchWeb(query: String, maxResults: Int = 5): Result<List<WebSearchResult>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val encoded = URLEncoder.encode(query, "UTF-8")
                val url = "https://html.duckduckgo.com/html/?q=$encoded"
                val req = Request.Builder()
                    .url(url)
                    .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/126.0 Mobile Safari/537.36")
                    .get()
                    .build()

                val html = http.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) throw IllegalStateException("Search HTTP ${resp.code}")
                    resp.body?.string().orEmpty()
                }

                val doc = Jsoup.parse(html)
                val items = mutableListOf<WebSearchResult>()
                for (el in doc.select("div.result")) {
                    val a = el.selectFirst("a.result__a") ?: continue
                    val title = a.text().trim()
                    val href = a.attr("href").trim()
                    val snippet = el.selectFirst("a.result__snippet")?.text()?.trim().orEmpty()
                    if (title.isNotBlank() && href.startsWith("http")) {
                        items.add(WebSearchResult(title, href, snippet))
                    }
                    if (items.size >= maxResults) break
                }
                items
            }
        }

    suspend fun fetchWebpageText(url: String, maxChars: Int = 4500): Result<String> =
        withContext(Dispatchers.IO) {
            runCatching {
                require(url.startsWith("https://") || url.startsWith("http://")) {
                    "Invalid URL scheme."
                }
                val req = Request.Builder()
                    .url(url)
                    .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/126.0 Mobile Safari/537.36")
                    .get()
                    .build()
                val html = http.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) throw IllegalStateException("HTTP ${resp.code}")
                    resp.body?.string().orEmpty()
                }
                val doc = Jsoup.parse(html)
                doc.select("script, style, nav, footer, header, aside").remove()
                val title = doc.title()
                val bodyText = doc.body()?.text()?.replace(Regex("\\s+"), " ")?.trim().orEmpty()
                "Title: $title\nURL: $url\nContent:\n${bodyText.take(maxChars)}"
            }
        }

    suspend fun conductMultiStepResearch(
        topic: String,
        onStep: (String) -> Unit
    ): Result<ResearchReportEntity> = withContext(Dispatchers.IO) {
        runCatching {
            val apiKey = configStore.geminiApiKey
            val model = configStore.selectedModel

            onStep("Searching sources for: $topic")
            val searchResults = searchWeb(topic, maxResults = 5).getOrDefault(emptyList())

            val extractedPages = mutableListOf<String>()
            val sourceUrls = mutableListOf<String>()
            for ((index, item) in searchResults.take(3).withIndex()) {
                onStep("Reading source ${index + 1}: ${item.title.take(40)}...")
                sourceUrls.add(item.url)
                val pageText = fetchWebpageText(item.url, maxChars = 2500).getOrNull()
                if (pageText != null) {
                    extractedPages.add(pageText)
                } else {
                    extractedPages.add("Title: ${item.title}\nURL: ${item.url}\nSnippet: ${item.snippet}")
                }
            }

            onStep("Synthesizing and comparing findings with Gemini...")
            val summary = if (configStore.googleSearchGrounding && extractedPages.isEmpty()) {
                geminiClient.generateWithSearchGrounding(
                    apiKey = apiKey,
                    model = model,
                    prompt = "Research thoroughly and compare options for: $topic. Provide clear structured findings and recommendations."
                ).getOrThrow()
            } else {
                val synthesisPrompt = buildString {
                    appendLine("Research Topic: $topic")
                    appendLine("Analyze, compare, and summarize the following sources clearly for the user:")
                    extractedPages.forEachIndexed { idx, content ->
                        appendLine("--- SOURCE ${idx + 1} ---")
                        appendLine(content)
                    }
                }
                if (configStore.googleSearchGrounding) {
                    geminiClient.generateWithSearchGrounding(apiKey, model, synthesisPrompt).getOrThrow()
                } else {
                    geminiClient.generateWithTools(
                        apiKey = apiKey,
                        model = model,
                        systemInstruction = "You are JARVIS Research Analyst. Synthesize multiple sources clearly and objectively.",
                        history = emptyList(),
                        userMessage = synthesisPrompt,
                        executeTool = { com.jarvis.ai.gemini.ToolExecutionResult(false, "No tools in synthesis") }
                    ).getOrThrow()
                }
            }

            val report = ResearchReportEntity(
                query = topic,
                summary = summary,
                sourcesJson = JSONArray(sourceUrls).toString(),
                persona = runCatching { personaProvider().name }.getOrDefault("JARVIS")
            )
            val id = dao.insertResearchReport(report)
            report.copy(id = id)
        }
    }
}
