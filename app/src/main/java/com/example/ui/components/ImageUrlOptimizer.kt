package com.example.ui.components

import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

private val SIGNED_QUERY_KEYS = setOf(
    "sig", "signature", "token", "access_token", "auth", "expires", "expiry",
    "x-amz-signature", "x-amz-credential", "x-amz-date", "x-amz-expires",
    "x-goog-signature", "x-goog-credential", "x-goog-date", "x-goog-expires",
    "key-pair-id", "policy", "se", "sp", "sv", "sr", "spr", "st",
)

private fun decodeQueryPart(value: String): String =
    runCatching { URLDecoder.decode(value, StandardCharsets.UTF_8.name()) }.getOrDefault(value)

private fun encodeQueryPart(value: String): String =
    URLEncoder.encode(value, StandardCharsets.UTF_8.name()).replace("+", "%20")

private fun parseQuery(rawQuery: String?): LinkedHashMap<String, String> {
    val result = linkedMapOf<String, String>()
    rawQuery.orEmpty().split('&').filter { it.isNotBlank() }.forEach { pair ->
        val key = decodeQueryPart(pair.substringBefore('='))
        val value = decodeQueryPart(pair.substringAfter('=', ""))
        if (key.isNotBlank()) result[key] = value
    }
    return result
}

private fun buildUrl(uri: URI, path: String, query: Map<String, String>): String {
    val queryString = query.entries.joinToString("&") { (key, value) ->
        if (value.isEmpty()) encodeQueryPart(key) else "${encodeQueryPart(key)}=${encodeQueryPart(value)}"
    }
    return buildString {
        append(uri.scheme).append("://").append(uri.rawAuthority).append(path)
        if (queryString.isNotEmpty()) append('?').append(queryString)
        uri.rawFragment?.let { append('#').append(it) }
    }
}

/**
 * Returns a smaller CDN variant only for known image services or when the
 * original URL already carries recognized resize parameters. Arbitrary source
 * URLs and signed URLs are returned unchanged, so this never invents a proxy
 * or breaks a publisher URL. ArticleImage falls back to the original if a
 * generated WordPress/Wikimedia variant does not exist.
 */
fun optimizedImageUrl(rawUrl: String, targetWidthPx: Int, targetHeightPx: Int): String {
    val clean = rawUrl.trim()
    if (!clean.startsWith("https://", ignoreCase = true)) return clean
    val width = targetWidthPx.coerceIn(160, 1440)
    val height = targetHeightPx.coerceIn(90, 1080)

    val uri = runCatching { URI(clean) }.getOrNull() ?: return clean
    val host = uri.host?.lowercase().orEmpty()
    if (host.isBlank()) return clean
    val query = parseQuery(uri.rawQuery)
    if (query.keys.any { it.lowercase() in SIGNED_QUERY_KEYS }) return clean

    var path = uri.rawPath.orEmpty().ifBlank { "/" }

    // YouTube thumbnails: maxresdefault can be very large; hq/mq are enough for cards.
    if (host == "i.ytimg.com" || host.endsWith(".ytimg.com")) {
        path = path.replace(
            Regex("/(?:maxresdefault|sddefault|hqdefault|mqdefault)\\.jpg$", RegexOption.IGNORE_CASE),
            if (width >= 560) "/hqdefault.jpg" else "/mqdefault.jpg",
        )
        return buildUrl(uri, path, emptyMap())
    }

    // Wikimedia Commons thumbnail service. Only standard widths are served
    // (720px returns HTTP 400), so snap up to the next allowed bucket.
    if (host == "upload.wikimedia.org" || host == "thumb.wikimedia.org") {
        val wikiWidth = listOf(250, 330, 500, 960, 1280, 1920)
            .firstOrNull { it >= width } ?: 1920
        val thumbWidth = Regex("/(\\d+)px-")
        path = when {
            path.contains("/thumb/") && thumbWidth.containsMatchIn(path) ->
                path.replace(thumbWidth, "/${wikiWidth}px-")
            Regex("^/wikipedia/[^/]+/[0-9a-f]/[0-9a-f]{2}/[^/]+\\.(?:jpe?g|png|webp)$", RegexOption.IGNORE_CASE)
                .matches(path) -> {
                val fileName = path.substringAfterLast('/')
                val dir = path.substringBeforeLast('/')
                "$dir/thumb/${fileName}/${wikiWidth}px-$fileName".replace(
                    "/wikipedia/",
                    "/wikipedia/",
                ).let { candidate ->
                    // Commons layout is /wikipedia/<project>/thumb/a/ab/File.jpg/720px-File.jpg
                    val parts = path.split('/').filter { it.isNotEmpty() }
                    if (parts.size == 5) {
                        "/${parts[0]}/${parts[1]}/thumb/${parts[2]}/${parts[3]}/${parts[4]}/${wikiWidth}px-${parts[4]}"
                    } else {
                        candidate
                    }
                }
            }
            else -> path
        }
        return buildUrl(uri, path, query)
    }

    // Google user-content size suffix, e.g. =w1600-h900-c or =s1600.
    if (host.endsWith(".googleusercontent.com") || host == "googleusercontent.com") {
        val sizedPath = path.replace(
            Regex("=(?:w\\d+|h\\d+|s\\d+)(?:-h\\d+|-w\\d+)?(?:-[a-z0-9-]+)?$", RegexOption.IGNORE_CASE),
            "=w$width-h$height-c",
        )
        path = if (sizedPath != path) sizedPath else "$path=w$width-h$height-c"
        return buildUrl(uri, path, query)
    }

    // Cloudinary fetch/upload transformations.
    if (host == "res.cloudinary.com" && path.contains("/image/upload/")) {
        val afterUpload = path.substringAfter("/image/upload/")
        val firstSegment = afterUpload.substringBefore('/')
        val looksTransformed = firstSegment.contains(',') ||
            Regex("^(?:w|h|c|q|f|ar|dpr|e|g|x|y|z|r|b|o|l|u|t)_").containsMatchIn(firstSegment)
        if (!looksTransformed) {
            path = path.replace(
                "/image/upload/",
                "/image/upload/w_$width,h_$height,c_fill,q_auto,f_auto/",
            )
        } else {
            path = path.replace(
                Regex("w_\\d+"),
                "w_$width",
            ).replace(
                Regex("h_\\d+"),
                "h_$height",
            )
        }
        return buildUrl(uri, path, query)
    }

    val isImgix = host == "images.unsplash.com" || host.endsWith(".imgix.net") || query.containsKey("ixlib")
    val isWordPressPhoton = Regex("^i[0-2]\\.wp\\.com$").matches(host)
    val isWordPressUpload = path.contains("/wp-content/uploads/")

    if (isWordPressUpload) {
        val sized = path.replace(
            Regex("-(\\d{2,4})x(\\d{2,4})(?=\\.(?:jpe?g|png|webp|avif)$)", RegexOption.IGNORE_CASE),
            "-${width}x${height}",
        )
        if (sized != path) return buildUrl(uri, sized, query)
    }

    if (isImgix) {
        query["w"] = width.toString()
        query["h"] = height.toString()
        query["fit"] = "crop"
        query["auto"] = "format,compress"
        query["q"] = "75"
        query.remove("dpr")
        return buildUrl(uri, path, query)
    }

    if (isWordPressPhoton) {
        query["w"] = width.toString()
        query["h"] = height.toString()
        query["crop"] = "1"
        query["quality"] = "75"
        query.remove("resize")
        query.remove("fit")
        return buildUrl(uri, path, query)
    }

    // Generic CDNs: only shrink parameters the publisher already put in the URL.
    var changed = false
    fun setIfPresent(keys: List<String>, value: String) {
        keys.firstOrNull { query.containsKey(it) }?.let { key ->
            if (query[key] != value) {
                query[key] = value
                changed = true
            }
        }
    }
    setIfPresent(listOf("w", "width", "imwidth", "maxwidth", "max_width"), width.toString())
    setIfPresent(listOf("h", "height", "imheight", "maxheight", "max_height"), height.toString())

    query["resize"]?.let { resize ->
        val updated = when {
            resize.contains('x') -> "${width}x${height}"
            resize.contains(',') -> "$width,$height"
            resize.all { it.isDigit() } -> width.toString()
            else -> resize
        }
        if (updated != resize) {
            query["resize"] = updated
            changed = true
        }
    }
    listOf("q", "quality").firstOrNull { query.containsKey(it) }?.let { key ->
        val current = query[key]?.toIntOrNull()
        if (current == null || current > 78) {
            query[key] = "75"
            changed = true
        }
    }
    if (query.containsKey("dpr") && query["dpr"] != "1") {
        query["dpr"] = "1"
        changed = true
    }

    return if (changed) buildUrl(uri, path, query) else clean
}
