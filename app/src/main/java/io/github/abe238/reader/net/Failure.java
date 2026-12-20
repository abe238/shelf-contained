package io.github.abe238.reader.net;

import java.io.IOException;

/** A failed request. It carries only a code: no address, login or cause, so nothing private can reach a log. */
final class Failure extends IOException {
    final String code;

    Failure(String code) {
        super(code);
        this.code = code;
    }
}
