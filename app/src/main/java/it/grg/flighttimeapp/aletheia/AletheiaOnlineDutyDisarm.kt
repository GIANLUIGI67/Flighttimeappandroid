package it.grg.flighttimeapp.aletheia

/**
 * Online mode / Online send path must drop pending duty confirmability.
 * [AletheiaChatActivity] calls this; unit tests exercise the same hook (not a bare
 * [AletheiaDutySession.disarmConfirm] invented only in the test).
 */
object AletheiaOnlineDutyDisarm {
    /**
     * Online path: drop pending confirmability.
     * R7.7: after a successful online turn, also clear a recalled critical unanswered aside.
     */
    fun onOnlinePath(conversationId: String, clearCriticalAside: Boolean = true) {
        val session = AletheiaDutySessions.forConversation(conversationId)
        session.disarmConfirm()
        if (clearCriticalAside) {
            session.clearUnansweredAside()
        }
    }
}
