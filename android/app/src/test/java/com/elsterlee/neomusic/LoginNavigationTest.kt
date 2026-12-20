package com.elsterlee.neomusic

import android.net.Uri
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LoginNavigationTest {
    @Test fun keepsTheLoginPageOnTheOfficialSite() {
        assertTrue(trustedLoginPage(Uri.parse("https://music.163.com/")))
        assertTrue(trustedLoginPage(Uri.parse("https://reg.163.com/")))
        assertFalse(trustedLoginPage(Uri.parse("http://music.163.com/")))
        assertFalse(trustedLoginPage(Uri.parse("https://music.163.com.example.com/")))
        assertFalse(trustedLoginPage(Uri.parse("https://music.163.com@example.com/")))
        assertFalse(trustedLoginPage(Uri.parse("file:///sdcard/index.html")))
    }
}
