/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published
 * by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package app.gyrolet.mpvrx.repository.ai

import app.gyrolet.mpvrx.network.awaitResponse
import app.gyrolet.mpvrx.data.network.credentials.NetworkCredentialCipher
import app.gyrolet.mpvrx.data.network.credentials.AndroidNetworkCredentialKey
import java.util.Base64
import java.util.UUID
import java.security.SecureRandom
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import okhttp3.FormBody
import org.json.JSONObject
import org.json.JSONArray
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

@Serializable
private data class OpenAiModel(
  val id: String,
  val pricing: JsonObject? = null,
)

@Serializable
private data class OpenAiModelListResponse(
  val data: List<OpenAiModel> = emptyList(),
)

@Serializable
private data class OpenAiMessage(
  val role: String,
  val content: String,
)

@Serializable
private data class OpenAiChatRequest(
  val model: String,
  val messages: List<OpenAiMessage>,
  val temperature: Double? = null,
  @SerialName("max_completion_tokens") val maxCompletionTokens: Int = 200,
)

@Serializable
private data class CompatibleChatRequest(
  val model: String,
  val messages: List<OpenAiMessage>,
  val temperature: Double,
  @SerialName("max_tokens") val maxTokens: Int,
)

class OpenAiClient(
  private val client: OkHttpClient,
  private val json: Json,
  private val baseUrl: () -> String = { BASE_URL },
  private val providerName: String = "OpenAI",
  private val compatible: Boolean = false,
) : AiClient {
  companion object {
    private const val BASE_URL = "https://api.openai.com/v1"
    private val JSON_MEDIA_TYPE = "application/json".toMediaType()
  }

  private val apiClient: OkHttpClient =
    client.withAiChatTimeouts()

  override suspend fun fetchModels(apiKey: String): Result<List<AiModelInfo>> =
    withContext(Dispatchers.IO) {
      runCatchingCancellable {
        val target = endpoint("models")
        val request = requestBuilder(target, apiKey).get().build()

        apiClient.newCall(request).awaitResponse().use { response ->
          val body = response.body.string()
          if (!response.isSuccessful) {
            throw Exception(
              "$providerName at $target returned HTTP ${response.code}: ${AiResponseParser.error(
                json,
                body,
                apiKey,
                200,
              )}",
            )
          }

          val parsed = json.decodeFromString<OpenAiModelListResponse>(body)
          parsed.data.map { model ->
            AiModelInfo(
              id = model.id,
              displayName = model.id,
              isFree = AiModelPricing.isZeroCost(model.pricing),
            )
          }
        }
      }
    }

  override suspend fun verifyKey(apiKey: String): Result<String> =
    withContext(Dispatchers.IO) {
      runCatchingCancellable {
        val target = endpoint("models")
        val request = requestBuilder(target, apiKey).get().build()

        apiClient.newCall(request).awaitResponse().use { response ->
          if (!response.isSuccessful) {
            throw Exception(
              "$providerName at $target returned HTTP ${response.code}: ${AiResponseParser.error(
                json,
                response.body.string(),
                apiKey,
                200,
              )}",
            )
          }
          if (compatible) "Endpoint ready" else "API key verified successfully"
        }
      }
    }

  override suspend fun generateContent(
    apiKey: String,
    model: String,
    instruction: String,
    userInput: String,
    options: AiGenerationOptions,
  ): Result<AiGeneratedContent> =
    withContext(Dispatchers.IO) {
      runCatchingCancellable {
        val messages =
          listOf(
            OpenAiMessage(
              role =
                if (!compatible &&
                  isReasoningModel(model)
                ) {
                  "developer"
                } else {
                  "system"
                },
              content = instruction,
            ),
            OpenAiMessage(role = "user", content = userInput),
          )
        val requestBody =
          if (compatible) {
            json.encodeToString(
              CompatibleChatRequest.serializer(),
              CompatibleChatRequest(model, messages, options.temperature, options.maxTokens),
            )
          } else {
            json.encodeToString(
              OpenAiChatRequest.serializer(),
              OpenAiChatRequest(
                model = model,
                messages = messages,
                temperature = options.temperature.takeUnless { isReasoningModel(model) },
                maxCompletionTokens = options.maxTokens,
              ),
            )
          }

        val target = endpoint("chat/completions")
        val request =
          requestBuilder(target, apiKey)
            .post(requestBody.toRequestBody(JSON_MEDIA_TYPE))
            .build()

        apiClient.newCall(request).awaitResponse().use { response ->
          val body = response.body.string()
          if (!response.isSuccessful) {
            throw Exception(
              "$providerName at $target returned HTTP ${response.code}: ${AiResponseParser.error(
                json,
                body,
                apiKey,
                200,
              )}",
            )
          }
          AiResponseParser.openAiCompatible(json, body, providerName)
        }
      }
    }

  private fun endpoint(path: String): HttpUrl = compatibleEndpoint(baseUrl(), providerName, path)

  private fun requestBuilder(
    target: HttpUrl,
    apiKey: String,
  ): Request.Builder =
    Request.Builder().url(target).apply {
      if (apiKey.isNotBlank()) {
        require(apiKey.all { it.code in 0x21..0x7e }) { "API key must be a single printable token without spaces" }
        header("Authorization", "Bearer $apiKey")
      }
    }

  private fun isReasoningModel(model: String): Boolean {
    val id = model.substringAfterLast('/').lowercase()
    return id.matches(Regex("^o\\d.*")) ||
      id.matches(Regex("^gpt-[5-9].*")) ||
      id.contains("reasoning") ||
      id.contains("codex")
  }
}

internal fun compatibleEndpoint(baseUrl: String, providerName: String, path: String): HttpUrl {
  val url = baseUrl.trim().trimEnd('/').toHttpUrlOrNull()
  requireNotNull(url) { "$providerName base URL must be an absolute HTTP or HTTPS URL" }
  require(url.username.isEmpty() && url.password.isEmpty() && url.query == null && url.fragment == null) {
    "$providerName base URL must not contain credentials, a query, or a fragment"
  }
  return url.newBuilder().addPathSegments(path).build()
}

internal fun parseLoginCallback(line: String, path: String, state: String?): HttpUrl? {
  if (!line.startsWith("GET $path?") || !line.trimEnd().endsWith(" HTTP/1.1")) return null
  val url = ("http://127.0.0.1" + line.substringAfter("GET ").substringBefore(' ')).toHttpUrlOrNull()
    ?: return null
  if (url.encodedPath != path || (state != null && url.queryParameterValues("state") != listOf(state))) return null
  if (url.queryParameterValues("client_id").size > 1) return null
  val codes = url.queryParameterValues("code")
  val errors = url.queryParameterValues("error")
  return url.takeIf { codes.size + errors.size == 1 && !(codes + errors).single().isNullOrBlank() }
}

/** ChatGPT plan access is separate from OpenAI API billing. Only the opaque session ID reaches UI. */
internal class BrowserAiClient(context: android.content.Context) : AiClient {
  private val http = OkHttpClient.Builder().followRedirects(false).retryOnConnectionFailure(false)
    .readTimeout(90, java.util.concurrent.TimeUnit.SECONDS).build()
  private val directory = context.noBackupFilesDir
  private val store = android.util.AtomicFile(java.io.File(directory, "chatgpt-session"))
  private val registration = android.util.AtomicFile(java.io.File(directory, "chatgpt-registration"))
  private val cipher = NetworkCredentialCipher(AndroidNetworkCredentialKey::getOrCreate)
  private val mutex = Mutex()
  private val resource = "https://api.openai.com/v1"
  private val issuer = "https://auth.openai.com"
  private val random = SecureRandom()
  private val encoder = Base64.getUrlEncoder().withoutPadding()
  private val active = kotlinx.coroutines.flow.MutableStateFlow(
    if (store.baseFile.exists()) UUID.randomUUID().toString() else "",
  )
  val session: kotlinx.coroutines.flow.StateFlow<String> = active

  private fun randomValue() = encoder.encodeToString(ByteArray(32).also(random::nextBytes))

  private fun save(file: android.util.AtomicFile, value: JSONObject) {
    val bytes = cipher.encrypt(value.toString()).toByteArray()
    val stream = file.startWrite()
    try {
      stream.write(bytes)
      file.finishWrite(stream)
    } catch (e: Exception) {
      file.failWrite(stream)
      throw e
    }
  }

  private fun read(file: android.util.AtomicFile) = JSONObject(cipher.decrypt(String(file.readFully())))

  suspend fun disconnect() = withContext(Dispatchers.IO) {
    mutex.withLock {
      store.delete()
      active.value = ""
    }
  }

  private suspend fun request(builder: Request.Builder): JSONObject =
    http.newCall(builder.build()).awaitResponse().use {
      check(it.isSuccessful) { "Provider returned HTTP ${it.code}" }
      JSONObject(it.body.string())
    }

  // Listen only on loopback, for this attempt. A random path binds OpenRouter's callback.
  private suspend fun callback(
    server: java.net.ServerSocket,
    path: String,
    state: String?,
  ): HttpUrl {
    server.soTimeout = 400
    while (true) {
      currentCoroutineContext().ensureActive()
      val socket = try { server.accept() } catch (_: java.net.SocketTimeoutException) { continue }
      socket.use {
        it.soTimeout = 1000
        val line = try {
          val input = java.io.BufferedInputStream(it.getInputStream())
          buildString {
            while (length < 8192) {
              val ch = input.read()
              if (ch < 0 || ch == 10) break
              append(ch.toChar())
            }
          }
        } catch (_: java.io.IOException) { "" }
        val url = parseLoginCallback(line, path, state) ?: return@use
        val reply = "HTTP/1.1 200 OK\r\nCache-Control: no-store\r\nContent-Type: text/plain\r\n" +
          "Connection: close\r\n\r\nReturn to mpvRx to finish signing in."
        it.getOutputStream().write(reply.toByteArray())
        return url
      }
    }
  }

  suspend fun signIn(router: Boolean, open: (String) -> Unit): String = withContext(Dispatchers.IO) {
    withTimeout(180000L) {
      val verifier = randomValue()
      val challenge = encoder.encodeToString(java.security.MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray()))
      val state = randomValue()
      val nonce = randomValue()
      val path = if (router) "/callback/$state" else "/auth/callback"
      val profile = when {
        router -> JSONObject()
        registration.baseFile.exists() -> read(registration)
        else -> JSONObject().put("host", "urn:uuid:${UUID.randomUUID()}").also { save(registration, it) }
      }
      val previous = profile.optString("client")
      val listener = java.net.ServerSocket(0, 4, java.net.InetAddress.getByName("127.0.0.1"))
      val redirect = "http://${if (router) "localhost" else "127.0.0.1"}:${listener.localPort}$path"
      val result = listener.use {
        val url = android.net.Uri.parse(if (router) "https://openrouter.ai/auth" else "$issuer/api/accounts/authorize")
          .buildUpon().appendQueryParameter("code_challenge", challenge)
          .appendQueryParameter("code_challenge_method", "S256")
        if (router) {
          url.appendQueryParameter("callback_url", redirect)
        } else {
          url.appendQueryParameter("client_id", previous.ifBlank { "dynamic_agent_client" })
            .appendQueryParameter("ext_agent_host_id", profile.getString("host"))
            .appendQueryParameter("response_type", "code").appendQueryParameter("redirect_uri", redirect)
            .appendQueryParameter("scope", "openid profile email offline_access resource.invoke chatgpt.tokens.use.direct")
            .appendQueryParameter("resource", resource).appendQueryParameter("state", state)
            .appendQueryParameter("nonce", nonce)
          if (previous.isBlank()) url.appendQueryParameter("agent_name_hint", "mpvRx")
        }
        withContext(Dispatchers.Main) { open(url.build().toString()) }
        callback(listener, path, if (router) null else state)
      }
      check(result.queryParameter("error") == null)
      val code = requireNotNull(result.queryParameter("code")).also { require(it.isNotBlank()) }
      if (router) {
        val body = JSONObject().put("code", code).put("code_verifier", verifier).put("code_challenge_method", "S256")
        request(Request.Builder().url("https://openrouter.ai/api/v1/auth/keys")
          .post(body.toString().toRequestBody("application/json".toMediaType()))).getString("key")
          .also { check(it.isNotBlank()) }
      } else {
        val client = result.queryParameter("client_id") ?: previous
        require(client.isNotBlank() && client != "dynamic_agent_client" && (previous.isBlank() || previous == client))
        profile.put("client", client)
        save(registration, profile)
        val tokens = exchange(client, FormBody.Builder().add("grant_type", "authorization_code")
          .add("code", code).add("redirect_uri", redirect).add("code_verifier", verifier))
        val subject = validateIdentity(tokens.getString("id_token"), client, nonce)
        check(!profile.has("subject") || profile.getString("subject") == subject)
        mutex.withLock {
          save(registration, profile.put("subject", subject))
          save(store, tokens)
          active.value = UUID.randomUUID().toString()
        }
        active.value
      }
    }
  }

  private suspend fun validateIdentity(token: String, client: String, nonce: String): String {
    val parts = token.split('.')
    require(parts.size == 3)
    val decoder = Base64.getUrlDecoder()
    val header = JSONObject(String(decoder.decode(parts[0])))
    check(header.getString("alg") == "RS256")
    val keys = request(Request.Builder().url("$issuer/.well-known/jwks.json")).getJSONArray("keys")
    val key = (0 until keys.length()).map(keys::getJSONObject).single {
      it.getString("kid") == header.getString("kid") && it.getString("kty") == "RSA"
    }
    fun component(name: String) = java.math.BigInteger(1, decoder.decode(key.getString(name)))
    val publicKey = java.security.KeyFactory.getInstance("RSA").generatePublic(
      java.security.spec.RSAPublicKeySpec(component("n"), component("e")),
    )
    val signature = java.security.Signature.getInstance("SHA256withRSA")
    signature.initVerify(publicKey)
    signature.update("${parts[0]}.${parts[1]}".toByteArray())
    check(signature.verify(decoder.decode(parts[2])))
    val claims = JSONObject(String(decoder.decode(parts[1])))
    val aud = claims.get("aud")
    check(aud == client || (aud is JSONArray && aud.length() == 1 && aud.getString(0) == client))
    check(claims.getString("iss") == issuer && claims.getString("nonce") == nonce)
    check(claims.getLong("exp") > System.currentTimeMillis() / 1000)
    return claims.getString("sub").also { check(it.isNotBlank()) }
  }

  private suspend fun exchange(client: String, form: FormBody.Builder): JSONObject {
    val tokens = request(Request.Builder().url("$issuer/api/accounts/oauth/token")
      .post(form.add("client_id", client).add("resource", resource).build()))
    check("chatgpt.tokens.use.direct" in tokens.getString("scope").split(' ')) { "ChatGPT plan permission required" }
    check(tokens.getString("access_token").isNotBlank() && tokens.getString("refresh_token").isNotBlank())
    return tokens.put("client", client).put("expiry", System.currentTimeMillis() / 1000 + tokens.getLong("expires_in"))
  }

  private suspend fun authorized(sessionId: String, path: String): Request.Builder = mutex.withLock {
    check(sessionId.isNotBlank() && sessionId == active.value) { "Sign in again" }
    var tokens = read(store)
    if (tokens.getLong("expiry") <= System.currentTimeMillis() / 1000 + 30) {
      tokens = exchange(tokens.getString("client"), FormBody.Builder()
        .add("grant_type", "refresh_token").add("refresh_token", tokens.getString("refresh_token")))
      save(store, tokens)
    }
    Request.Builder().url("$resource/$path").header("Authorization", "Bearer " + tokens.getString("access_token"))
  }

  override suspend fun fetchModels(apiKey: String) = withContext(Dispatchers.IO) {
    runCatchingCancellable {
      val models = request(authorized(apiKey, "models")).getJSONArray("models")
      (0 until models.length()).mapNotNull { index ->
        val model = models.getJSONObject(index)
        if (model.optString("visibility") != "list") return@mapNotNull null
        val slug = model.getString("slug")
        AiModelInfo(slug, model.optString("display_name", slug))
      }
    }
  }

  override suspend fun verifyKey(apiKey: String) = fetchModels(apiKey).map { "ChatGPT ready" }

  override suspend fun generateContent(
    apiKey: String,
    model: String,
    instruction: String,
    userInput: String,
    options: AiGenerationOptions,
  ): Result<AiGeneratedContent> = withContext(Dispatchers.IO) {
    runCatchingCancellable {
      val payload = JSONObject().put("model", model).put("instructions", instruction)
        .put("stream", true).put("store", false)
        .put("input", JSONArray().put(JSONObject().put("role", "user").put("content", userInput)))
      val builder = authorized(apiKey, "responses").header("Accept", "text/event-stream")
        .post(payload.toString().toRequestBody("application/json".toMediaType()))
      http.newCall(builder.build()).awaitResponse().use { response ->
        check(response.isSuccessful) { "ChatGPT returned HTTP ${response.code}" }
        val source = response.body.source()
        val output = StringBuilder()
        var complete = false
        while (!complete) {
          currentCoroutineContext().ensureActive()
          check(apiKey == active.value)
          val line = source.readUtf8Line() ?: break
          if (!line.startsWith("data:")) continue
          val data = line.removePrefix("data:").trim()
          if (data == "[DONE]") break
          val event = JSONObject(data)
          when (event.optString("type")) {
            "response.output_text.delta" -> output.append(event.getString("delta"))
            "response.completed" -> complete = true
            "response.failed", "response.incomplete", "error" -> error("ChatGPT request incomplete")
          }
        }
        check(complete && output.isNotBlank()) { "No complete ChatGPT answer" }
        AiGeneratedContent(output.toString())
      }
    }
  }
}
