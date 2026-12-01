package ru.ofd.marking.supervisors;

public record Supervisor(Long id, String name, String matrixUserId, boolean active, String dmRoomId) {
}
