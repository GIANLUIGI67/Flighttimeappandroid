package it.grg.flighttimeapp.aletheia

/**
 * Online mode / Online send path must drop pending duty confirmability.
 * [AletheiaChatActivity] calls this; unit tests exercise the same hook (not a bare
 * [AletheiaDutySession.disarmConfirm] invented only in the test).
 */
object AletheiaOnlineDutyDisarm {
    fun onOnlinePath(conversationId: String) {
        AletheiaDutySessions.forConversation(conversationId).disarmConfirm()
    }
}
