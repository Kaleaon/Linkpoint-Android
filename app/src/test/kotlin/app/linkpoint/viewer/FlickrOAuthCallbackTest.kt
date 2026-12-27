package app.linkpoint.viewer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FlickrOAuthCallbackTest {

    @Test
    fun parsesValidFlickrOAuthCallbackUri() {
        val parsed = FlickrOAuthCallbackParser.parse(
            "linkpoint://oauth/flickr?oauth_token=req-tok-123&oauth_verifier=987-654-321",
        )
        assertEquals(
            FlickrOAuthCallback(oauthToken = "req-tok-123", oauthVerifier = "987-654-321"),
            parsed,
        )
    }

    @Test
    fun ignoresNonFlickrOrIncompleteUris() {
        assertNull(FlickrOAuthCallbackParser.parse(null))
        assertNull(FlickrOAuthCallbackParser.parse(""))
        assertNull(FlickrOAuthCallbackParser.parse("secondlife://Ahern/128/128/25"))
        assertNull(FlickrOAuthCallbackParser.parse("linkpoint://pay/resident"))
        assertNull(FlickrOAuthCallbackParser.parse("linkpoint://oauth/other?oauth_token=a&oauth_verifier=b"))
        assertNull(FlickrOAuthCallbackParser.parse("linkpoint://oauth/flickr?oauth_token=a"))
        assertNull(FlickrOAuthCallbackParser.parse("linkpoint://oauth/flickr?oauth_verifier=b"))
        assertNull(FlickrOAuthCallbackParser.parse("https://maps.secondlife.com/secondlife/Ahern/128/128/25"))
    }
}
