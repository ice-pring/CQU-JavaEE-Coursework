package labgate.domain;

public record Permission(
    String code, String label, String kind, String targetKind, boolean builtIn) {}
