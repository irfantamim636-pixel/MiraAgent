package com.example.mira.ai

import com.example.mira.core.Prefs
import com.example.mira.security.SecureStore
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** An OpenAI compatible chat endpoint. Built in ones store their key in their own encrypted slot. */
data class Connector(
    val id: String, val name: String, val url: String, val model: String, val key: String,
    val enabled: Boolean, val builtInSlot: String? = null
)

object Connectors {
    private val builtIns = listOf(
        Triple("Groq", SecureStore.GROQ, "https://api.groq.com/openai/v1" to "llama-3.3-70b-versatile"),
        Triple("OpenRouter", SecureStore.OPENROUTER, "https://openrouter.ai/api/v1" to "openrouter/auto"),
        Triple("NVIDIA", SecureStore.NVIDIA, "https://integrate.api.nvidia.com/v1" to "meta/llama-3.1-8b-instruct"),
    )

    private fun saved(): JSONObject = runCatching { JSONObject(SecureStore.get(SecureStore.CONNECTORS)) }.getOrDefault(JSONObject())

    private fun write(root: JSONObject) {
        SecureStore.put(SecureStore.CONNECTORS, root.toString())
        Prefs.changes.value++
    }

    fun builtIn(): List<Connector> = builtIns.map { (name, slot, cfg) ->
        val o = saved().optJSONObject("builtin")?.optJSONObject(name)
        Connector(name, name, cfg.first, o?.optString("model")?.ifEmpty { null } ?: cfg.second, SecureStore.get(slot),
            o?.optBoolean("enabled", true) ?: true, slot)
    }

    fun custom(): List<Connector> {
        val a = saved().optJSONArray("custom") ?: return emptyList()
        return (0 until a.length()).map { a.getJSONObject(it) }.map {
            Connector(it.getString("id"), it.getString("name"), it.getString("url"), it.getString("model"),
                it.optString("key"), it.optBoolean("enabled", true))
        }
    }

    fun all() = builtIn() + custom()
    fun usable() = all().filter { it.enabled && (it.key.isNotEmpty() || it.builtInSlot == null) }

    fun save(c: Connector) {
        val root = saved()
        if (c.builtInSlot != null) {
            SecureStore.put(c.builtInSlot, c.key)
            val b = root.optJSONObject("builtin") ?: JSONObject().also { root.put("builtin", it) }
            b.put(c.name, JSONObject().put("model", c.model).put("enabled", c.enabled))
        } else {
            val list = custom().toMutableList()
            val i = list.indexOfFirst { it.id == c.id }
            if (i >= 0) list[i] = c else list.add(c.copy(id = c.id.ifEmpty { UUID.randomUUID().toString() }))
            root.put("custom", toJson(list))
        }
        write(root)
    }

    fun delete(id: String) = write(saved().put("custom", toJson(custom().filter { it.id != id })))

    private fun toJson(list: List<Connector>) = JSONArray().also { a ->
        list.forEach {
            a.put(JSONObject().put("id", it.id).put("name", it.name).put("url", it.url).put("model", it.model)
                .put("key", it.key).put("enabled", it.enabled))
        }
    }
}

data class Answer(val text: String, val provider: String)

/** Gemini first, then enabled connectors; failing providers rest for one hour. */
object Router {
    private const val COOLDOWN = 60 * 60 * 1000L

    fun coolingDown(name: String) = Prefs.cooldownUntil(name) > System.currentTimeMillis()

    private fun penalise(name: String, e: Throwable) {
        // Being offline is not the provider's fault; only quota and server/API errors trigger the cooldown.
        if (e is ApiException && e.code != 503) Prefs.setCooldown(name, System.currentTimeMillis() + COOLDOWN)
    }

    suspend fun chat(c: Connector, system: String, prompt: String): String {
        val base = c.url.trim().trimEnd('/')
        require(base.startsWith("https://")) { "Connector URL must use https://" }
        val url = if (base.endsWith("/chat/completions")) base else "$base/chat/completions"
        val body = JSONObject().put("model", c.model).put("messages", JSONArray()
            .put(JSONObject().put("role", "system").put("content", system))
            .put(JSONObject().put("role", "user").put("content", prompt)))
        val req = Request.Builder().url(url).post(Http.json(body.toString()))
        if (c.key.isNotEmpty()) req.header("Authorization", "Bearer ${c.key}")
        val res = JSONObject(Http.text(req.build()))
        val text = res.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message")?.optString("content").orEmpty().trim()
        if (text.isEmpty()) throw ApiException(502, "${c.name} returned an empty reply")
        return text
    }

    suspend fun ask(system: String, prompt: String): Answer {
        val errors = ArrayList<String>()
        if (Gemini.key().isNotEmpty() && !coolingDown("Gemini")) {
            try {
                return Answer(Gemini.generate(system, prompt), "Gemini")
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                penalise("Gemini", e); errors.add("Gemini: ${e.message}")
            }
        }
        for (c in Connectors.usable().filter { !coolingDown(it.name) }) {
            try {
                return Answer(chat(c, system, prompt), c.name)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                penalise(c.name, e); errors.add("${c.name}: ${e.message}")
            }
        }
        if (errors.isEmpty()) errors.add("No AI provider is available. Add a key in Settings, or wait for the cooldown to end.")
        throw ApiException(503, errors.joinToString("\n"))
    }

    suspend fun askAll(system: String, prompt: String): Answer = coroutineScope {
        val targets = Connectors.usable().filter { !coolingDown(it.name) }
        if (targets.isEmpty()) return@coroutineScope ask(system, prompt)
        val replies = targets.map { c ->
            async {
                try {
                    withTimeoutOrNull(60_000) { c.name to chat(c, system, prompt) }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    penalise(c.name, e); null
                }
            }
        }.awaitAll().filterNotNull()
        if (replies.isEmpty()) return@coroutineScope ask(system, prompt)
        if (replies.size == 1 || Gemini.key().isEmpty() || coolingDown("Gemini"))
            return@coroutineScope Answer(replies.first().second, replies.first().first)
        val judge = buildString {
            append("Question:\n").append(prompt).append("\n\nCandidate answers:\n")
            replies.forEachIndexed { i, r -> append("\n[${i + 1}] ${r.second}\n") }
            append("\nReply with only the number of the most accurate and helpful answer.")
        }
        val pick = try {
            Regex("\\d+").find(Gemini.generate("You are a strict answer judge.", judge))?.value?.toIntOrNull()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            penalise("Gemini", e); null
        }
        val best = replies.getOrElse((pick ?: 1) - 1) { replies.first() }
        Answer(best.second, "${best.first} (best of ${replies.size})")
    }
}
