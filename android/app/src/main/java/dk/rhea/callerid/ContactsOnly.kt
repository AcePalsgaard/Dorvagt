package dk.rhea.callerid

/** Evaluated after excluding saved contacts. A null verdict means the lookup failed.
 * The server can return "safe" for reasons other than explicit user approval.
 */
internal fun rejectUnsaved(contactsOnly: Boolean, verdict: String?, reason: String?): Boolean =
    contactsOnly && verdict != null && reason != "on allowlist"
