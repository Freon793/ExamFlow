package examflow.server.service;

/** 仅保存可直接显示给操作者的业务提示。 */
public final class BusinessException extends RuntimeException {
    public BusinessException(String message) {
        super(message);
    }
}
