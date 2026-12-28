package app.linkpoint.core

/**
 * Internal wiring container connecting [ViewerSession] to its Kotlin `by`-delegated domain
 * implementations before `this` is constructed.
 */
internal class ViewerSessionDelegateRuntime {
    lateinit var session: ViewerSession
        private set

    fun attach(session: ViewerSession) {
        this.session = session
    }

    val world = ViewerSessionWorldDelegate(this)
    val inventory = ViewerSessionInventoryDelegate(this)
    val appearance = ViewerSessionAppearanceDelegate(this)
    val social = ViewerSessionSocialDelegate(this)
    val mediaVoice = ViewerSessionMediaVoiceDelegate(this)
    val buildStudio = ViewerSessionBuildStudioDelegate(this)
}
