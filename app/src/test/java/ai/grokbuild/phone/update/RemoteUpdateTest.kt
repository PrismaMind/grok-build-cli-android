package ai.grokbuild.phone.update

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteUpdateTest {
    @Test
    fun onlyADebugBuildHonorsTheRemoteAction() {
        assertTrue(remoteUpdateRequested(debug = true, action = REMOTE_UPDATE_ACTION))
        assertFalse(remoteUpdateRequested(debug = false, action = REMOTE_UPDATE_ACTION))
        assertFalse(remoteUpdateRequested(debug = true, action = "android.intent.action.MAIN"))
        assertFalse(remoteUpdateRequested(debug = true, action = null))
    }

    @Test
    fun aRunningInstallIsLeftAlone() {
        assertTrue(remoteInstallBlocked(updateBusy = true, updateFraction = 0.12f))
        assertFalse(remoteInstallBlocked(updateBusy = true, updateFraction = -1f))
        assertFalse(remoteInstallBlocked(updateBusy = false, updateFraction = 1f))
    }
}
