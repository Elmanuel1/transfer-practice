package com.example.transfers.config;

import jakarta.validation.Constraint;
import jakarta.validation.Payload;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** The checks on an Idempotency-Key header, for every endpoint that takes one. */
@NotBlank(message = "Idempotency-Key must not be blank")
@Size(max = 255, message = "Idempotency-Key must have at most 255 characters")
@Constraint(validatedBy = {})
@Target(ElementType.PARAMETER)
@Retention(RetentionPolicy.RUNTIME)
public @interface IdempotencyKey {

    String message() default "Idempotency-Key is not valid";

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};
}
