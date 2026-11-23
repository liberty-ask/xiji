package com.xiji.entity.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import lombok.Data;

/**
 * 处理家庭申请请求DTO
 * @author liberty
 */
@Data
public class ProcessApplicationRequest {

    @NotNull(message = "{validation.applicationId.required}")
    private Long id; // Application ID
    
    @NotBlank(message = "{validation.action.required}")
    @Pattern(regexp = "^(approve|reject)$", message = "{validation.action.pattern}")
    private String action; // "approve" or "reject"
}
