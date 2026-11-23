package com.xiji.entity.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 修改密码请求DTO
 * @author liberty
 */
@Data
public class ChangePasswordRequest {
    
    @NotBlank(message = "{validation.oldPassword.required}")
    private String oldPassword;
    
    @NotBlank(message = "{validation.newPassword.required}")
    @Size(min = 6, max = 50, message = "{validation.newPassword.length}")
    private String newPassword;
}
