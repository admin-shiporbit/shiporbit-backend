package com.shiporbit.backend.exception;

import com.shiporbit.backend.error.ErrorCode;

public class InvalidVerificationTokenException extends ShipOrbitException {

    public InvalidVerificationTokenException(String message) {
        super(ErrorCode.INVALID_VERIFICATION_TOKEN, message);
    }
}

