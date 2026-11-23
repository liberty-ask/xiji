package com.xiji.entity.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import lombok.Data;

/**
 * 发送短信验证码请求DTO
 * @author liberty
 */
@Data
public class SendSmsCodeRequest {
    
    @NotBlank(message = "{validation.phone.required}")
    private String phone;
}
