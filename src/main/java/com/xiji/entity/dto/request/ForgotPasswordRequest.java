package com.xiji.entity.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 忘记密码请求DTO
 * @author liberty
 */
@Data
public class ForgotPasswordRequest {
    
    @NotBlank(message = "{validation.phone.required}")
    private String phone;
    
    @NotBlank(message = "{validation.code.required}")
    private String code;
    
    @NotBlank(message = "{validation.newPassword.required}")
    @Size(min = 6, max = 50, message = "{validation.newPassword.length}")
    private String newPassword;
}
