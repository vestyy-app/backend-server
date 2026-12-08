package com.vestyy.backend.http.common.exception;

import com.vestyy.backend.http.common.ErrorCode;
import lombok.AllArgsConstructor;
import lombok.Getter;
import org.springframework.http.HttpStatus;

@Getter
@AllArgsConstructor
public abstract class GenericException extends RuntimeException{

    protected ErrorCode errorCode;
    protected HttpStatus httpStatus;

    public GenericException(){
        super();
    }

    public GenericException(String message) {
        super(message);
    }

    public GenericException(ErrorCode errorCode, String message) {
        super(message);
        this.errorCode = errorCode;
    }

    public GenericException(ErrorCode errorCode, String message, Throwable e){
        super(message, e);
    }

    abstract public HttpStatus getHttpStatus();

}
