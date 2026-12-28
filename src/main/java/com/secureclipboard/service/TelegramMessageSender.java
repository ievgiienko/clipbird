package com.secureclipboard.service;

/** Narrow boundary around Telegram, which keeps operational notifications testable. */
public interface TelegramMessageSender {
    /** @return true only when Telegram accepted the message. */
    boolean sendMessage(long chatId, String text);
}
