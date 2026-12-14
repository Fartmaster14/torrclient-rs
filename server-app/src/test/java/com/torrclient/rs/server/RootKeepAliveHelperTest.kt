package com.torrclient.rs.server

import org.junit.Assert.assertTrue
import org.junit.Test

class RootKeepAliveHelperTest {

    @Test
    fun `buildKeepAliveShellCommand includes exact pid and package across oom deviceidle and appops`() {
        val cmd = RootKeepAliveHelper.buildKeepAliveShellCommand(1234, "com.torrclient.rs.server")

        assertTrue(cmd.contains("echo -900 > /proc/1234/oom_score_adj"))
        assertTrue(cmd.contains("dumpsys deviceidle whitelist +com.torrclient.rs.server"))
        assertTrue(cmd.contains("cmd appops set com.torrclient.rs.server RUN_ANY_IN_BACKGROUND allow"))
    }
}
