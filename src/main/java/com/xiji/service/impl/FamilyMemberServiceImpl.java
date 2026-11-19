package com.xiji.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.xiji.entity.domain.FamilyMember;
import com.xiji.mapper.FamilyMemberMapper;
import com.xiji.service.FamilyMemberService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.stream.Collectors;

/**
 * 家庭成员服务实现类
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class FamilyMemberServiceImpl extends ServiceImpl<FamilyMemberMapper, FamilyMember> 
        implements FamilyMemberService {
    
    @Override
    public List<Long> getUserFamilyIds(Long userId) {
        LambdaQueryWrapper<FamilyMember> queryWrapper = new LambdaQueryWrapper<>();
        queryWrapper.eq(FamilyMember::getUserId, userId);
        List<FamilyMember> members = list(queryWrapper);
        return members.stream()
            .map(FamilyMember::getFamilyId)
            .collect(Collectors.toList());
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean addMemberToFamily(Long familyId, Long userId, Integer role) {
        // 检查是否已经存在
        if (count(familyMemberQuery(familyId, userId)) > 0) {
            log.warn("用户已经是该家庭的成员，familyId={}，userId={}", familyId, userId);
            return false;
        }

        FamilyMember member = new FamilyMember();
        member.setFamilyId(familyId);
        member.setUserId(userId);
        member.setRole(role != null ? role : 0);
        member.setCreatedAt(LocalDateTime.now());
        
        boolean success = save(member);
        if (success) {
            log.info("用户加入家庭成功，familyId={}，userId={}，role={}", familyId, userId, role);
        } else {
            log.error("用户加入家庭失败，familyId={}，userId={}", familyId, userId);
        }
        return success;
    }
    
    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean removeMemberFromFamily(Long familyId, Long userId) {
        // 服务端权威关系表不走云同步，物理删除不留墓碑，唯一索引 (family_id, user_id, deleted) 天然成立
        boolean success = baseMapper.deleteByFamilyAndUser(familyId, userId) > 0;
        if (success) {
            log.info("用户退出家庭成功，familyId={}，userId={}", familyId, userId);
        } else {
            log.warn("用户退出家庭失败，familyId={}，userId={}", familyId, userId);
        }
        return success;
    }
    
    @Override
    public boolean isMemberOfFamily(Long familyId, Long userId) {
        return count(familyMemberQuery(familyId, userId)) > 0;
    }
    
    @Override
    public Integer getMemberRole(Long familyId, Long userId) {
        FamilyMember member = getOne(familyMemberQuery(familyId, userId));
        return member != null ? member.getRole() : null;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean updateSyncEnabledForAllFamilies(Long userId, Integer syncEnabled) {
        // 开关是账号级语义（客户端 vault.enabled 全家庭共享），一次更新
        // 该用户全部家庭的投影行；机制状态明文不涉隐私（见 D13 8.2）
        LambdaQueryWrapper<FamilyMember> queryWrapper = new LambdaQueryWrapper<>();
        queryWrapper.eq(FamilyMember::getUserId, userId);
        FamilyMember update = new FamilyMember();
        update.setSyncEnabled(syncEnabled);
        boolean success = update(update, queryWrapper);
        if (success) {
            log.info("同步开关投影已更新，userId={}，syncEnabled={}", userId, syncEnabled);
        } else {
            log.warn("同步开关投影更新失败，userId={}，syncEnabled={}", userId, syncEnabled);
        }
        return success;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean updatePublicKeyForAllFamilies(Long userId, String publicKey) {
        // 公钥是账号级材料（同一把 X25519 公钥跨家庭复用），一次更新该
        // 用户全部成员行；新批准入伙的行在下一轮客户端上报时补齐
        LambdaQueryWrapper<FamilyMember> queryWrapper = new LambdaQueryWrapper<>();
        queryWrapper.eq(FamilyMember::getUserId, userId);
        FamilyMember update = new FamilyMember();
        update.setPublicKey(publicKey);
        boolean success = update(update, queryWrapper);
        if (success) {
            log.info("成员公钥已更新，userId={}，length={}", userId, publicKey.length());
        } else {
            log.warn("成员公钥更新失败，userId={}", userId);
        }
        return success;
    }

    /** 家庭成员定位条件：familyId + userId（成员关系唯一键） */
    private LambdaQueryWrapper<FamilyMember> familyMemberQuery(Long familyId, Long userId) {
        LambdaQueryWrapper<FamilyMember> queryWrapper = new LambdaQueryWrapper<>();
        queryWrapper.eq(FamilyMember::getFamilyId, familyId)
                   .eq(FamilyMember::getUserId, userId);
        return queryWrapper;
    }
}

