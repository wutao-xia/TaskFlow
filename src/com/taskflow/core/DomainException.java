package com.taskflow.core;

/** 领域异常：业务规则不满足时抛出，UI 直接展示 message。 */
public class DomainException extends RuntimeException {
    public DomainException(String message) {
        super(message);
    }

    public DomainException(String message, Throwable cause) {
        super(message, cause);
    }
}
