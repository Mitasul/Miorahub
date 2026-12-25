package me.rerere.rikkahub.service

open class ChatSelectionException(message: String) : IllegalArgumentException(message)

class ChatItemNotFoundException(message: String) : ChatSelectionException(message)
