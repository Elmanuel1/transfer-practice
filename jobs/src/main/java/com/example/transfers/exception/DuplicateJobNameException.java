package com.example.transfers.exception;

import java.util.List;

public class DuplicateJobNameException extends RuntimeException {

    public DuplicateJobNameException(List<String> names) {
        super("Two jobs have the same name, so they would block each other: " + names);
    }
}
