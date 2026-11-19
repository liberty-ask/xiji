package com.xiji.entity.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 家庭成员关联实体类
 * @author liberty
 */
@TableName(value = "family_member")
@Data
@EqualsAndHashCode(callSuper = true)
public class FamilyMember extends BaseEntity {
    
    /**
     * 关联ID
     */
    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    /**
     * 家庭ID
     */
    private Long familyId;

    /**
     * 用户ID
     */
    private Long userId;
    
    /**
     * 角色：1-管理员，0-普通成员
     */
    private Integer role;

    /**
     * 同步开关投影：1-开启云备份同步，0-休眠（机制状态明文，仅展示用途，
     * 账号级真值在客户端 vault.enabled，由客户端开关切换时上报）
     */
    private Integer syncEnabled;

    /**
     * 成员 X25519 公钥（base64，32 字节）。公钥随成员关系下发：
     * 客户端开启云备份时上报，持有 F 的成员拉取成员列表即可包裹分发，
     * 不再依赖对方 vaultDoc 的增量可达性（其 updated_at 固定为 epoch，
     * 落在已推进游标之前，增量拉取永远够不到）。公钥属公开材料，
     * 私钥/F 永不上传，服务端仍零知识。
     */
    private String publicKey;
}

