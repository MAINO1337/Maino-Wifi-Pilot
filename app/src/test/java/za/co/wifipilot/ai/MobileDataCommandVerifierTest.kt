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

    @Test fun rejectsSettingsWriteFailureWhenUsingLegacyFallback() {
        assertFalse(MobileDataCommandVerifier.isConfirmed("1", "exit=1 denied", "", "1"))
    }

    @Test fun rejectsSettingsWriteExceptionWhenUsingLegacyFallback() {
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

    @Test fun telephonyDumpConfirmsActualEnabledStateEvenIfGlobalSettingIsStale() {
        val dump = "mUserDataEnabled=true"
        assertTrue(MobileDataCommandVerifier.isConfirmed("1", "ERROR:legacy setting denied", "", "0", dump))
    }

    @Test fun telephonyDumpConfirmsActualDisabledStateEvenIfGlobalSettingIsStale() {
        val dump = "mDataEnabled: false"
        assertTrue(MobileDataCommandVerifier.isConfirmed("0", "ERROR:legacy setting denied", "", "1", dump))
    }

    @Test fun telephonyDumpOverridesStaleMatchingGlobalSetting() {
        assertFalse(MobileDataCommandVerifier.isConfirmed("1", "", "", "1", "mUserDataEnabled=false"))
    }

    @Test fun conflictingSubscriptionStatesAreNotReportedAsConfirmed() {
        val dump = "mUserDataEnabled=true\nmUserDataEnabled=false"
        assertFalse(MobileDataCommandVerifier.isConfirmed("1", "", "", "1", dump))
    }

    @Test fun unavailableTelephonyStateUsesGlobalFallback() {
        assertTrue(MobileDataCommandVerifier.isConfirmed("0", "", "", "0", "no matching fields"))
    }

    @Test fun rejectsUnexecutedPrivilegeOperation() {
        assertFalse(MobileDataCommandVerifier.isConfirmed("1", "", "NOT_EXECUTED: wrong uid", "1"))
    }

    @Test fun telephonyReadbackReportsUnavailableWhenNoKnownFieldExists() {
        assertEquals("UNAVAILABLE", MobileDataCommandVerifier.telephonyReadback("no telephony data"))
    }

    @Test fun telephonyReadbackReportsConflictingValues() {
        assertEquals("CONFLICTING", MobileDataCommandVerifier.telephonyReadback("mDataEnabled=true mDataEnabled=false"))
    }

    @Test fun multiSimReadbackUsesTheDefaultPhoneInsteadOfCombiningBothSims() {
        val dump = "mIsDataEnabled=[true, false]\nmDefaultPhoneId=0"
        assertEquals("ON", MobileDataCommandVerifier.telephonyReadback(dump))
    }

    @Test fun multiSimReadbackCanSelectTheSecondDefaultPhone() {
        val dump = "mIsDataEnabled=[true, false]\nmDefaultPhoneId=1"
        assertEquals("OFF", MobileDataCommandVerifier.telephonyReadback(dump))
    }

    @Test fun multiSimReadbackFailsClosedWhenDefaultPhoneIndexIsMissing() {
        assertEquals(
            "CONFLICTING",
            MobileDataCommandVerifier.telephonyReadback("mIsDataEnabled=[true, false]")
        )
    }

    @Test fun multiSimReadbackFailsClosedWhenDefaultPhoneIndexIsOutOfRange() {
        assertEquals(
            "CONFLICTING",
            MobileDataCommandVerifier.telephonyReadback(
                "mIsDataEnabled=[true, false]\nmDefaultPhoneId=2"
            )
        )
    }

    @Test fun malformedMultiSimArrayDoesNotFallBackToAnUnrelatedGlobalField() {
        assertEquals(
            "CONFLICTING",
            MobileDataCommandVerifier.telephonyReadback(
                "mIsDataEnabled=[true, unknown]\nmDefaultPhoneId=0\nmDataEnabled=true"
            )
        )
    }

}
