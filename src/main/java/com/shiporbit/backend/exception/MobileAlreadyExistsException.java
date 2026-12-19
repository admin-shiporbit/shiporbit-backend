package com.shiporbit.backend.exception;

import com.shiporbit.backend.error.ErrorCode;

/** Error code ErrorCode.MOBILE_ALREADY_EXISTS (409). */
public class MobileAlreadyExistsException extends ShipOrbitException {

    public MobileAlreadyExistsException(String message) {
        super(ErrorCode.MOBILE_ALREADY_EXISTS, message);
    }
}
