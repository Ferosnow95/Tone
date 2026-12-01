package app.spaceeq

import app.spaceeq.core.SessionFilter
import org.junit.Assert.*
import org.junit.Test

class SessionFilterTest {
    @Test fun systemUidsAreSkipped() {
        assertTrue(SessionFilter.isSystem(1000, "android"))
        assertTrue(SessionFilter.isSystem(1013, null))
        assertTrue(SessionFilter.isSystem(9999, "x"))
    }
    @Test fun systemUidsOfOtherUsersAreSkipped() {
        // secondary user / work profile: userId * 100000 + appId
        assertTrue(SessionFilter.isSystem(1001000, null))
        assertTrue(SessionFilter.isSystem(15001000, "android"))
        assertEquals(1000, SessionFilter.appId(1001000))
    }
    @Test fun systemPackagesAreSkippedWithoutAUid() {
        assertTrue(SessionFilter.isSystem(null, "android"))
        assertTrue(SessionFilter.isSystemPkg("uid:1000")); assertTrue(SessionFilter.isSystemPkg("uid:1001041"))
        assertFalse(SessionFilter.isSystemPkg("uid:10123"))
        assertFalse(SessionFilter.isSystemPkg(null))
    }
    @Test fun realAppsPass() {
        assertFalse(SessionFilter.isSystem(10234, "com.spotify.music"))
        assertFalse(SessionFilter.isSystem(1010234, "com.spotify.music"))     // same app in another user
        assertFalse(SessionFilter.isSystem(-1, "com.google.android.youtube"))
        assertFalse(SessionFilter.isSystem(null, "com.android.chrome"))
    }
}
