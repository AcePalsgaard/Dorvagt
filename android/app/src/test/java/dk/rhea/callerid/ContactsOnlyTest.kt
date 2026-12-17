package dk.rhea.callerid

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ContactsOnlyTest {
    @Test fun explicitApprovalBypassesContactsOnly() {
        assertFalse(rejectUnsaved(true, "safe", "on allowlist"))
    }

    @Test fun safeDoesNotImplyApproval() {
        assertTrue(rejectUnsaved(true, "safe", null))
        assertTrue(rejectUnsaved(true, "safe", "assigned"))
    }

    @Test fun unsavedNumbersAreRejectedEvenWithUnknownVerdict() {
        for (verdict in listOf("unknown", "suspicious", "spam")) {
            assertTrue(rejectUnsaved(true, verdict, null))
        }
    }

    @Test fun missingResponseFailsOpen() {
        assertFalse(rejectUnsaved(true, null, null))
    }

    @Test fun disabledLeavesNormalSpamHandlingInControl() {
        assertFalse(rejectUnsaved(false, "unknown", null))
        assertFalse(rejectUnsaved(false, "spam", "on blocklist"))
    }
}
