package za.co.wifipilot.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MobileDataCommandVerifierTest {
    @Test fun confirmsWhenBothCommandsAndReadbackMatch() {
        assertTrue(MobileDataCommandVerifier.isConfirmed("1", "", "", "1"))
    }

    @Test fun confirmsOffWhenBothCommandsAndReadbackMatch() {
        assertTrue(MobileDataCommandVerifier.isConfirmed("0", "(no output)", "(no output)", "0"))
    }

    @Test fun rejectsMismatchedReadback() {
        assertFalse(MobileDataCommandVerifier.isConfirmed("1", "", "", "0"))
    }

    @Test fun rejectsEmptyReadback() {
        assertFalse(MobileDataCommandVerifier.isConfirmed("1", "", "", ""))
    }

    @Test fun rejectsSettingsWriteFailure() {
        assertFalse(MobileDataCommandVerifier.isConfirmed("1", "exit=1 denied", "", "1"))
    }

    @Test fun rejectsSettingsWriteException() {
        assertFalse(MobileDataCommandVerifier.isConfirmed("1", "ERROR:SecurityException", "", "1"))
    }

    @Test fun rejectsTelephonyCommandFailureEvenIfGlobalSettingMatches() {
        assertFalse(MobileDataCommandVerifier.isConfirmed("0", "", "exit=1 permission denied", "0"))
    }

    @Test fun rejectsTelephonyCommandExceptionEvenIfGlobalSettingMatches() {
        assertFalse(MobileDataCommandVerifier.isConfirmed("0", "", "ERROR:IOException", "0"))
    }

    @Test fun acceptsHarmlessCommandOutput() {
        assertTrue(MobileDataCommandVerifier.isConfirmed("1", "updated", "enabled", "1"))
    }

    @Test fun comparisonIsWhitespaceTolerantForReadback() {
        assertTrue(MobileDataCommandVerifier.isConfirmed("1", "", "", " 1\n"))
    }

    @Test fun doesNotAcceptSubstringMatch() {
        assertFalse(MobileDataCommandVerifier.isConfirmed("1", "", "", "10"))
    }

    @Test fun verifierIsDeterministic() {
        val args = listOf("0", "", "", "0")
        assertEquals(
            MobileDataCommandVerifier.isConfirmed(args[0], args[1], args[2], args[3]),
            MobileDataCommandVerifier.isConfirmed(args[0], args[1], args[2], args[3])
        )
    }
}
