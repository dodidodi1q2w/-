package com.example

import com.example.ui.components.optimizedImageUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ImageUrlOptimizerTest {
  @Test
  fun wikimediaThumb_snapsToStandardWidth() {
    // 720px is not a served Wikimedia width (HTTP 400); 960 is.
    val out = optimizedImageUrl(
      "https://thumb.wikimedia.org/wikipedia/commons/thumb/3/35/Deepseek_login_error.png/1280px-Deepseek_login_error.png?utm_source=commons",
      720, 405,
    )
    assertTrue(out.contains("/960px-Deepseek_login_error.png"))
  }

  @Test
  fun wikimediaUpload_buildsThumb() {
    val out = optimizedImageUrl(
      "https://upload.wikimedia.org/wikipedia/commons/a/a1/Server.jpg", 720, 405,
    )
    assertTrue(out.contains("/thumb/a/a1/Server.jpg/960px-Server.jpg"))
  }

  @Test
  fun signedUrl_unchanged() {
    val signed = "https://cdn.example.com/img.jpg?w=2000&signature=abc123&expires=999"
    assertEquals(signed, optimizedImageUrl(signed, 720, 405))
  }

  @Test
  fun imgixAndPhotonAndYoutube_shrink() {
    assertTrue(
      optimizedImageUrl("https://images.unsplash.com/photo-1?auto=format&w=2400&q=90", 720, 405)
        .contains("w=720"),
    )
    assertTrue(
      optimizedImageUrl("https://i0.wp.com/site.com/a.jpg?w=1600", 720, 405).contains("w=720"),
    )
    assertTrue(
      optimizedImageUrl("https://i.ytimg.com/vi/abcdefghijk/maxresdefault.jpg", 720, 405)
        .contains("hqdefault"),
    )
  }

  @Test
  fun unknownCdn_unchanged() {
    val url = "https://publisher.example.com/images/hero.jpg"
    assertEquals(url, optimizedImageUrl(url, 720, 405))
  }
}
