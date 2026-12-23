package com.reservation.saga.domain;

/** Bir geçiş: saga'nın yeni hali ve aynı işlemde gönderilecek komut. */
public record Transition(Saga saga, Command command) {}
