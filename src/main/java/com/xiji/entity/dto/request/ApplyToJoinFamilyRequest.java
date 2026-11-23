package com.xiji.entity.dto.request;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 申请加入家庭请求DTO
 * @author liberty
 */
@Data
public class ApplyToJoinFamilyRequest {

    @NotNull(message = "{validation.familyId.required}")
    private Long familyId;
    
    @Size(max = 200, message = "{validation.note.max.length}")
    private String note;
}
