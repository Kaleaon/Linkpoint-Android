package app.linkpoint.core.inventory

class FakeAisTransport(
    private val httpClient: (
        method: String,
        url: String,
        body: String?,
        headers: Map<String, String>,
    ) -> AisHttpResponse,
) : AisTransport {
    override suspend fun execute(
        method: String,
        url: String,
        body: String?,
        headers: Map<String, String>,
    ): AisHttpResponse {
        val response = httpClient(method, url, body, headers)
        if (response.statusCode == 405 || response.statusCode == 501) {
            throw AisCapabilityUnavailableException(
                response.statusCode,
                "WebDAV verb $method unavailable or blocked by grid endpoint: HTTP ${response.statusCode}",
            )
        }
        if (response.statusCode !in 200..299) {
            throw AisHttpException(
                response.statusCode,
                "AIS HTTP $method request failed with status code ${response.statusCode}",
            )
        }
        return response
    }
}
