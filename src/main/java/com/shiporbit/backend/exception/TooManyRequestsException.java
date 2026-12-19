package com.shiporbit.backend.exception;

import com.shiporbit.backend.error.ErrorCode;

public class TooManyRequestsException extends ShipOrbitException{
    public TooManyRequestsException(String message) {
        super(ErrorCode.TOO_MANY_REQUESTS, message);
    }
}
