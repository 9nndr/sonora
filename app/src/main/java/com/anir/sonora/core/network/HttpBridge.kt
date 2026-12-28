package com.anir.sonora.core.network

import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.toRequestBody
import com.anir.sonora.report.ErrorReporter
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException

/** Bridges NewPipeExtractor HTTP calls onto Sonora's shared OkHttpClient. */
class HttpBridge(private val client: OkHttpClient) : Downloader() {

    override fun execute(request: Request): Response {
        val body = request.dataToSend()?.toRequestBody()
        val builder = okhttp3.Request.Builder()
            .method(request.httpMethod(), body)
            .url(request.url())
            .addHeader("User-Agent", DESKTOP_USER_AGENT)

        request.headers().forEach { (name, values) ->
            builder.removeHeader(name)
            values.forEach { builder.addHeader(name, it) }
        }

        // The same headers Music Lite sends: without them YouTube answers with its consent page.
        InnerTubeSession.headers(request.url()).forEach { (name, value) ->
            builder.removeHeader(name)
            builder.addHeader(name, value)
        }

        val sentHeaders = builder.build().headers

        client.newCall(builder.build()).execute().use { response ->
            if (response.code == 429) {
                throw ReCaptchaException("يوتيوب طلب تحقق / حدّد الطلبات", request.url())
            }
            val text = response.body?.string()
            val contentType = response.header("Content-Type").orEmpty()
            val html = text != null && text.trimStart().startsWith("<")
            if (response.code >= 400 || (html && contentType.contains("html", ignoreCase = true))) {
                ErrorReporter.log(
                    "network",
                    buildString {
                        append("HTTP ${response.code} ${request.httpMethod()} ${request.url()}")
                        append(" -> ${response.request.url}")
                        append(" type=${contentType.ifBlank { "?" }}")
                        append(" sent=[${sentHeaders.names().joinToString(",")}]")
                        append(" visitor=${InnerTubeSession.visitorData()?.take(8) ?: "none"}")
                        append(" body=${text?.take(400)?.replace("\n", " ")}")
                    },
                )
            }
            return Response(
                response.code,
                response.message,
                response.headers.toMultimap(),
                text,
                response.request.url.toString(),
            )
        }
    }

    companion object {
        const val DESKTOP_USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:140.0) Gecko/20100101 Firefox/140.0"
    }
}
