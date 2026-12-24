package com.shiporbit.backend.exception;

import com.shiporbit.backend.error.ErrorCode;

public class InvalidResetTokenException extends ShipOrbitException{
    public InvalidResetTokenException(String message) {
        super(ErrorCode.INVALID_RESET_TOKEN, message);
    }
}
