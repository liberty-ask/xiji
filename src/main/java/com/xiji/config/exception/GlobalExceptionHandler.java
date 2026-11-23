package com.xiji.config.exception;

import com.xiji.common.i18n.MsgUtils;
import com.xiji.common.response.ResultVo;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.BindException;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.ConstraintViolationException;
import java.util.Set;

/**
 * 全局异常处理器
 * @author liberty
 */
@Slf4j
@RestControllerAdvice
@ControllerAdvice(basePackages = "com.xiji")
public class GlobalExceptionHandler {

    /**
     * 处理参数验证失败异常（@RequestBody @Valid）
     */
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResultVo handleMethodArgumentNotValidException(MethodArgumentNotValidException ex) {
        FieldError fieldError = ex.getBindingResult().getFieldError();
        String errorMessage = fieldError != null
            ? fieldError.getDefaultMessage()
            : MsgUtils.get("common.validation.failed");
        log.warn("参数验证失败，message={}", errorMessage);
        return ResultVo.error(errorMessage);
    }

    /**
     * 处理参数验证失败异常（@ModelAttribute @Valid）
     */
    @ExceptionHandler(BindException.class)
    public ResultVo handleBindException(BindException ex) {
        FieldError fieldError = ex.getBindingResult().getFieldError();
        String errorMessage = fieldError != null
            ? fieldError.getDefaultMessage()
            : MsgUtils.get("common.validation.failed");
        log.warn("参数验证失败，message={}", errorMessage);
        return ResultVo.error(errorMessage);
    }

    /**
     * 处理参数验证失败异常（@RequestParam @Valid）
     */
    @ExceptionHandler(ConstraintViolationException.class)
    public ResultVo handleConstraintViolationException(ConstraintViolationException ex) {
        Set<ConstraintViolation<?>> violations = ex.getConstraintViolations();
        String errorMessage = violations.stream()
            .map(ConstraintViolation::getMessage)
            .findFirst()
            .orElse(MsgUtils.get("common.validation.failed"));
        log.warn("参数验证失败，message={}", errorMessage);
        return ResultVo.error(errorMessage);
    }

    // 处理权限不足/未登录，UnauthorizedException：未登录类返回401，权限不足类返回403
    @ExceptionHandler(UnauthorizedException.class)
    public ResponseEntity<ResultVo> handleUnauthorizedException(UnauthorizedException ex) {
        log.warn("鉴权失败，status={}，message={}", ex.getStatus(), ex.getMessage());
        return ResponseEntity.status(ex.getStatus())
                .body(ResultVo.error(ex.getStatus(), MsgUtils.get("permission.denied", ex.getMessage())));
    }

    @ExceptionHandler(Exception.class)
    public ResultVo error(Exception e) {
        log.error("系统异常", e);
        // 生产环境不返回详细异常信息
        String message = MsgUtils.get("common.system.error");
        // 开发环境可以返回详细错误信息
        if (log.isDebugEnabled()) {
            message += "：" + e.getMessage();
        }
        return ResultVo.error(message);
    }

}
