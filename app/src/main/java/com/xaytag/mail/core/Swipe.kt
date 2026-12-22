package com.xaytag.mail.core

/** Was der Nutzer für eine Wischrichtung einstellen kann. */
enum class SwipeAction(val label: String) {
    TOGGLE_READ("Mark as read / unread"),
    TRASH("Move to Trash"),
    ARCHIVE("Archive"),
    SPAM("Move to Spam"),
    NONE("Do nothing"),
}

/** Was ein Wischen bei einer bestimmten Mail tatsächlich tut. */
sealed interface SwipeEffect {
    val label: String

    data class SetRead(val read: Boolean) : SwipeEffect {
        override val label get() = if (read) "Mark as read" else "Mark as unread"
    }

    data class Move(val to: Box) : SwipeEffect {
        override val label get() = "Move to ${to.label}"
    }
}

/** Liegt die Mail schon im Zielordner, holt dieselbe Geste sie zurück in den Posteingang. */
fun swipeEffect(action: SwipeAction, mail: MailHeader): SwipeEffect? {
    val target = when (action) {
        SwipeAction.NONE -> return null
        SwipeAction.TOGGLE_READ -> return SwipeEffect.SetRead(!mail.read)
        SwipeAction.TRASH -> Box.TRASH
        SwipeAction.ARCHIVE -> Box.ARCHIVE
        SwipeAction.SPAM -> Box.SPAM
    }
    return SwipeEffect.Move(if (mail.box == target) Box.INBOX else target)
}
