package com.xiji.entity.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 手机端注册请求DTO
 * @author liberty
 */
@Data
public class MobileRegisterRequest {
    
    @NotBlank(message = "{validation.phone.required}")
    private String phone;
    
    @NotBlank(message = "{validation.code.required}")
    private String code;
    
    @NotBlank(message = "{validation.password.required}")
    @Size(min = 6, max = 50, message = "{validation.password.length}")
    private String password;

    @NotBlank(message = "{validation.nickname.required}")
    @Size(max = 50, message = "{validation.nickname.max.length}")
    private String nickname;
}
