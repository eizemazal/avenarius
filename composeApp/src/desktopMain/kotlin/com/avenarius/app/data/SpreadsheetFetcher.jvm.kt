package com.avenarius.app.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration

private val desktopHttpClient: HttpClient by lazy {
    HttpClient
        .newBuilder()
        .connectTimeout(Duration.ofSeconds(20))
        .followRedirects(HttpClient.Redirect.NORMAL)
        .build()
}

actual val PlatformSpreadsheetFetcher: SpreadsheetFetcher =
    SpreadsheetFetcher { url ->
        withContext(Dispatchers.IO) {
            val uri = URI.create(url)
            if (uri.scheme.equals("file", ignoreCase = true)) {
                File(uri).inputStream().use { readBoundedSpreadsheetBytes(it) }
            } else {
                val request =
                    HttpRequest
                        .newBuilder(uri)
                        .timeout(Duration.ofSeconds(30))
                        .header("User-Agent", "Mozilla/5.0 Avenarius/1.0")
                        .GET()
                        .build()
                val response = desktopHttpClient.send(request, HttpResponse.BodyHandlers.ofInputStream())
                response.body().use { body ->
                    val headers = response.headers()
                    readValidatedSpreadsheetHttpResponse(
                        requestUrl = url,
                        statusCode = response.statusCode(),
                        finalHost = response.uri().host.orEmpty(),
                        contentType = headers.firstValue("Content-Type").orElse(null),
                        contentLength = headers.firstValueAsLong("Content-Length").orElse(-1L),
                        bodyStream = body,
                    )
                }
            }
        }
    }
