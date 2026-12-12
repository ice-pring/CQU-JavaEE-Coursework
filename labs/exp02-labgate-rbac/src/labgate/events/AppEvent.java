package labgate.events;

public record AppEvent(String ownerId, String kind, String message) {}
