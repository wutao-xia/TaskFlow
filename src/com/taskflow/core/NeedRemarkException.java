package com.taskflow.core;

/**
 * 「这次操作还差一句原因」。
 *
 * <p>和普通的 {@link DomainException} 分开，是因为 UI 对这两种情况要做的事完全相反：
 * 普通领域异常要弹错误框告诉用户「不行」，而这个要弹输入框让用户「补一句再试」。
 * 早先靠字符串匹配判断，改一个字就失效，所以单独给个类型。
 */
public class NeedRemarkException extends DomainException {
    public NeedRemarkException(String message) {
        super(message);
    }
}
