package com.indiaai.tomato.support;

/** A model gave no usable answer. The message never holds a part of the question. */
final class ModelFailure extends Exception {

    enum Kind {
        /** The next request will not help either: wrong key, model name or format. */
        OUR_MISTAKE,
        SILENT,
        OTHER
    }

    private final Kind kind;

    private ModelFailure(Kind kind, String message) {
        super(message);
        this.kind = kind;
    }

    static ModelFailure status(int status) {
        return new ModelFailure(
                switch (status) {
                    case 400, 401, 403, 404 -> Kind.OUR_MISTAKE;
                    default -> Kind.OTHER;
                },
                "status " + status);
    }

    static ModelFailure silent() {
        return new ModelFailure(Kind.SILENT, "no answer in time");
    }

    static ModelFailure broken(String how) {
        return new ModelFailure(Kind.OTHER, how);
    }

    Kind kind() {
        return kind;
    }
}
