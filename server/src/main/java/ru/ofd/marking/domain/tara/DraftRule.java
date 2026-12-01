package ru.ofd.marking.domain.tara;

public record DraftRule(String matchKind, String pattern, int priority, boolean active) {
}
