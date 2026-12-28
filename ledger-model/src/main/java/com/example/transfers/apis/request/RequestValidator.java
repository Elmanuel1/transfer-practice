package com.example.transfers.apis.request;

import build.buf.protovalidate.Config;
import build.buf.protovalidate.Validator;
import build.buf.protovalidate.ValidatorFactory;
import build.buf.protovalidate.exceptions.CompilationException;
import build.buf.protovalidate.exceptions.ValidationException;
import build.buf.validate.FieldPathElement;
import com.google.protobuf.Descriptors.FileDescriptor;
import com.google.protobuf.Message;
import java.util.Optional;
import java.util.stream.Collectors;

/** Checks requests against the rules in their proto file. */
public final class RequestValidator {

    private final Validator validator;

    // Reads all rules now. A first call would take too long otherwise, and a broken rule stops the start.
    public RequestValidator(FileDescriptor contract) {
        try {
            validator = ValidatorFactory.newBuilder()
                    .withConfig(Config.newBuilder().setFailFast(true).build())
                    .buildWithDescriptors(contract.getMessageTypes(), false);
        } catch (CompilationException broken) {
            throw new IllegalStateException(broken);
        }
    }

    /** Names the field and the rule it breaks. The value is left out, because it can be a name or an account number. */
    public Optional<String> findProblem(Message request) {
        try {
            return validator.validate(request).toProto().getViolationsList().stream()
                    .findFirst()
                    .map(violation -> {
                        String field = violation.getField().getElementsList().stream()
                                .map(FieldPathElement::getFieldName)
                                .collect(Collectors.joining("."));
                        return "%s %s".formatted(field, violation.getMessage()).strip();
                    });
        } catch (ValidationException broken) {
            throw new IllegalStateException(broken);
        }
    }
}
