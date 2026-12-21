package app.luma.profile

import app.luma.auth.AuthState

/** Everything the profile UI shows, resolved for the current account (guest or the signed-in Firebase UID). */
data class ProfileUi(
    val scope: String = ProfileStore.GUEST,
    val name: String = "",
    /** The profile's own explicit choice (null = not chosen). */
    val avatar: AvatarChoice? = null,
    val auth: AuthState = AuthState.SignedOut,
) {
    val signedIn: AuthState.SignedIn? get() = auth as? AuthState.SignedIn
    val googlePhoto: String? get() = signedIn?.photoUrl
    /** An explicit choice wins over the Google default; no choice and no Google photo = the monogram. */
    val shown: AvatarChoice get() = avatar ?: if (googlePhoto != null) AvatarChoice.Google else AvatarChoice.None

    companion object {
        /** Guest: Nana's own name. Signed in: a local override, else the Google display name, else Nana's name. */
        fun of(auth: AuthState, record: ProfileRecord, guestName: String): ProfileUi {
            val s = auth as? AuthState.SignedIn
            val name = if (s == null) guestName else record.name ?: s.name?.takeIf { it.isNotBlank() } ?: guestName
            // A Google choice only makes sense while signed in; a guest never sees another account's photo.
            val avatar = record.avatar?.takeUnless { it == AvatarChoice.Google && s?.photoUrl == null }
            return ProfileUi(record.scope, name, avatar, auth)
        }
    }
}
