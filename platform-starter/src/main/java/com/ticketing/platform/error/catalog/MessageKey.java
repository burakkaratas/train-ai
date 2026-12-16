package com.ticketing.platform.error.catalog;

/** Bir mesajın kimliği: kod ve dil ({@code PLT-SEC-0001}, {@code tr}). */
public record MessageKey(String code, String locale) {}
