package org.ytm.app.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ArtistInstagramTest {

    @Test
    fun urlBuilderValidatesSchemeAndEncodesArtistName() {
        assertEquals(
            "https://insta.example.com/artist/Charli%20XCX?limit=6",
            buildArtistInstagramUrl("https://insta.example.com/", "Charli XCX"),
        )
        assertEquals(
            "http://192.168.1.50:8088/artist/Arijit%20Singh?limit=12",
            buildArtistInstagramUrl("http://192.168.1.50:8088", "Arijit Singh", limit = 99),
        )
        assertNull(buildArtistInstagramUrl("", "Coldplay"))
        assertNull(buildArtistInstagramUrl("ftp://bad.host", "Coldplay"))
        assertNull(buildArtistInstagramUrl("https://insta.example.com", "   "))
        assertEquals("https://insta.example.com/health", buildInstagramBridgeHealthUrl("https://insta.example.com///"))
        assertNull(buildInstagramBridgeHealthUrl("not-a-url"))
    }

    @Test
    fun parsesInstagrapiBridgePayloadCleanly() {
        val raw = """
            {
              "username": "coldplay",
              "full_name": "Coldplay",
              "profile_pic_url": "https://cdn.example.com/dp.jpg",
              "is_verified": true,
              "profile_url": "https://www.instagram.com/coldplay/",
              "posts": [
                {
                  "id": "111",
                  "shortcode": "CxABC123",
                  "url": "https://www.instagram.com/p/CxABC123/",
                  "thumbnail_url": "https://cdn.example.com/p1.jpg",
                  "caption": "Live from Mumbai!",
                  "like_count": 245000,
                  "taken_at": 1730000000,
                  "is_video": false
                },
                {
                  "id": "222",
                  "shortcode": "CxDEF456",
                  "thumbnail_url": "https://cdn.example.com/p2.jpg",
                  "caption": "Soundcheck reel",
                  "like_count": 98000,
                  "taken_at": 1730001000,
                  "is_video": true
                },
                {
                  "id": "333",
                  "thumbnail_url": ""
                }
              ]
            }
        """.trimIndent()

        val feed = parseArtistInstagramJson(raw)
        assertNotNull(feed)
        assertEquals("coldplay", feed!!.username)
        assertTrue(feed.isVerified)
        assertEquals(2, feed.posts.size)
        assertEquals("Live from Mumbai!", feed.posts[0].caption)
        assertFalse(feed.posts[0].isVideo)
        assertEquals(245000, feed.posts[0].likeCount)
        assertEquals("https://www.instagram.com/p/CxDEF456/", feed.posts[1].url)
        assertTrue(feed.posts[1].isVideo)

        assertNull(parseArtistInstagramJson("""{"posts":[]}"""))
        assertNull(parseArtistInstagramJson("not-json"))
    }

    @Test
    fun parsesWikidataArtistEntityAndSocials() {
        val searchJson = """
            {
              "search": [
                {"id": "Q999", "label": "Coldplay", "description": "2010 film"},
                {"id": "Q45188", "label": "Coldplay", "description": "British rock band"}
              ]
            }
        """.trimIndent()
        assertEquals("Q45188", parseWikidataSearchEntityId(searchJson, "Coldplay"))

        val entityJson = """
            {
              "entities": {
                "Q45188": {
                  "claims": {
                    "P2003": [{"mainsnak": {"datavalue": {"value": "coldplay"}}}],
                    "P2002": [{"mainsnak": {"datavalue": {"value": "coldplay"}}}],
                    "P856": [{"mainsnak": {"datavalue": {"value": "https://www.coldplay.com/"}}}]
                  }
                }
              }
            }
        """.trimIndent()
        val socials = parseWikidataSocialsJson(entityJson, "Q45188")
        assertNotNull(socials)
        assertEquals("coldplay", socials!!.instagramHandle)
        assertEquals("https://www.instagram.com/coldplay/", socials.instagramUrl)
        assertEquals("https://x.com/coldplay", socials.twitterUrl)
        assertEquals("https://www.coldplay.com/", socials.websiteUrl)
    }

    @Test
    fun parsesInstagramWebProfileAndCookies() {
        val topSearch = """
            {
              "users": [
                {"user": {"username": "coldplay_fan", "full_name": "Coldplay Fans", "is_verified": false}},
                {"user": {"username": "coldplay", "full_name": "Coldplay", "is_verified": true}}
              ]
            }
        """.trimIndent()
        assertEquals("coldplay", parseInstagramTopSearchHandle(topSearch, "Coldplay"))

        val profile = """
            {
              "data": {
                "user": {
                  "username": "coldplay",
                  "full_name": "Coldplay",
                  "profile_pic_url_hd": "https://cdn.example.com/hd.jpg",
                  "is_verified": true,
                  "edge_owner_to_timeline_media": {
                    "edges": [
                      {
                        "node": {
                          "id": "555",
                          "shortcode": "CxReel9",
                          "is_video": true,
                          "thumbnail_src": "https://cdn.example.com/r.jpg",
                          "taken_at_timestamp": 1735000000,
                          "edge_media_to_caption": {"edges": [{"node": {"text": "New tour dates!"}}]},
                          "edge_liked_by": {"count": 120500}
                        }
                      }
                    ]
                  }
                }
              }
            }
        """.trimIndent()
        val feed = parseInstagramWebProfileJson(profile, "coldplay")
        assertNotNull(feed)
        assertEquals("coldplay", feed!!.username)
        assertEquals(1, feed.posts.size)
        assertEquals("https://www.instagram.com/reel/CxReel9/", feed.posts[0].url)
        assertEquals("New tour dates!", feed.posts[0].caption)
        assertEquals(120500, feed.posts[0].likeCount)

        assertNull(InstagramSignInActivity.extractInstagramSession("csrftoken=abc123; mid=xyz"))
        val session = InstagramSignInActivity.extractInstagramSession("mid=xyz; csrftoken=tok99; sessionid=1234567890%3Aabcde; ds_user_id=42")
        assertNotNull(session)
        assertEquals("sessionid=1234567890%3Aabcde; csrftoken=tok99; ds_user_id=42", session!!.first)
        assertEquals("tok99", session.second)
    }
}
