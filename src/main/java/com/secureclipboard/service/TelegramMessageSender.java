package com.secureclipboard.service;

/** Narrow boundary around Telegram, which keeps operational notifications testable. */
public interface TelegramMessageSender {
    void sendMessage(long chatId, String text);
}
