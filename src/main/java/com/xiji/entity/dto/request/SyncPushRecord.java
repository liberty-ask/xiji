package com.xiji.entity.dto.request;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 同步推送单条记录DTO
 * 业务字段全部以 AES-GCM 密文传输（nonce/ciphertext 为 base64 编码），
 * updated_at 为客户端毫秒时间戳（UTC），与 version 共同参与 LWW 仲裁。
 * @author liberty
 */
@Data
public class SyncPushRecord {

    /**
     * 记录ID（客户端生成UUIDv7）
     */
    @NotBlank(message = "{validation.recordId.required}")
    @Size(max = 36, message = "{validation.recordId.max.length}")
    private String id;

    /**
     * 版本号（LWW仲裁，高者胜）
     */
    @NotNull(message = "{validation.version.required}")
    @PositiveOrZero(message = "{validation.version.nonnegative}")
    private Long version;

    /**
     * 更新时间（客户端毫秒时间戳，UTC）
     */
    @NotNull(message = "{validation.updatedAt.required}")
    @PositiveOrZero(message = "{validation.updatedAt.nonnegative}")
    private Long updatedAt;

    /**
     * 墓碑标识：0-正常，1-已删除
     */
    @NotNull(message = "{validation.tombstone.required}")
    @Min(value = 0, message = "{validation.tombstone.range}")
    @Max(value = 1, message = "{validation.tombstone.range}")
    private Integer deleted;

    /**
     * AES-GCM nonce（base64编码）
     */
    @NotBlank(message = "{validation.nonce.required}")
    @Size(max = 64, message = "{validation.nonce.max.length}")
    private String nonce;

    /**
     * 业务密文（base64编码，含record_type+业务JSON）
     */
    @NotBlank(message = "{validation.cipher.required}")
    @Size(max = 65536, message = "{validation.cipher.max.length}")
    private String ciphertext;
}
