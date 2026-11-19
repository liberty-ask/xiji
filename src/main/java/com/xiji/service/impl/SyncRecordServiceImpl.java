package com.xiji.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.xiji.entity.domain.SyncRecord;
import com.xiji.entity.dto.request.SyncPushRecord;
import com.xiji.entity.dto.response.SyncPullRecord;
import com.xiji.entity.dto.response.SyncPullResponse;
import com.xiji.entity.dto.response.SyncPushItemResult;
import com.xiji.entity.dto.response.SyncPushResponse;
import com.xiji.mapper.SyncRecordMapper;
import com.xiji.service.SyncRecordService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 端到端加密同步记录服务实现
 * 密文哑仓库：LWW 仲裁（version 高者胜，同 version 看 updated_at 新者胜，完全相同幂等接受）、
 * (updated_at, id) 二元组游标分页拉取。服务端不解析密文内容。
 * @author liberty
 */
@Slf4j
@Service
public class SyncRecordServiceImpl extends ServiceImpl<SyncRecordMapper, SyncRecord>
        implements SyncRecordService {

    private static final int DEFAULT_PULL_LIMIT = 200;
    private static final int MAX_PULL_LIMIT = 2000;

    /**
     * 单次批量写入的批大小：显式指定，不依赖 MyBatis-Plus 默认的 1000。
     * 取 500 与单次请求 500 条上限对齐——一次 push 的插入/更新各自最多一次
     * flush，同时把单条 SQL 的体量约束在同一量级。
     */
    private static final int BATCH_WRITE_SIZE = 500;

    /**
     * push 事务超时（秒）
     */
    private static final int PUSH_TIMEOUT_SECONDS = 30;

    @Override
    @Transactional(rollbackFor = Exception.class, timeout = PUSH_TIMEOUT_SECONDS)
    public SyncPushResponse push(Long familyId, List<SyncPushRecord> records) {
        // 1. 先逐条 base64 解码构造实体；解码失败只拒绝该条，不影响其他条
        SyncRecord[] incoming = new SyncRecord[records.size()];
        Set<String> ids = new LinkedHashSet<>();
        for (int i = 0; i < records.size(); i++) {
            SyncPushRecord item = records.get(i);
            try {
                incoming[i] = toEntity(familyId, item);
                ids.add(item.getId());
            } catch (IllegalArgumentException e) {
                log.warn("同步记录base64解码失败，familyId={}，id={}", familyId, item.getId());
            }
        }

        // 2. 一次批量查询存量记录，只取 LWW 判定所需字段
        // 注意：不能附加 familyId 条件——跨家庭同 ID 记录必须能被查出来并拒绝，
        // 否则会被误判为新记录而插入，撞主键导致整批失败
        Map<String, SyncRecord> existingById = new HashMap<>();
        if (!ids.isEmpty()) {
            LambdaQueryWrapper<SyncRecord> wrapper = new LambdaQueryWrapper<>();
            wrapper.select(SyncRecord::getId, SyncRecord::getFamilyId,
                            SyncRecord::getVersion, SyncRecord::getUpdatedAt)
                    .in(SyncRecord::getId, ids);
            for (SyncRecord existing : list(wrapper)) {
                existingById.put(existing.getId(), existing);
            }
        }

        // 3. 内存 LWW 判定，按入参顺序逐条裁决；
        // 同一批内出现重复 ID 时以先到记录的裁决结果为基线，等价于旧实现逐条落库后再读回
        SyncPushItemResult[] results = new SyncPushItemResult[records.size()];
        Map<String, PendingWrite> pendingById = new LinkedHashMap<>();
        for (int i = 0; i < records.size(); i++) {
            SyncPushRecord item = records.get(i);
            SyncPushItemResult result = new SyncPushItemResult(item.getId(), false);
            results[i] = result;
            SyncRecord entity = incoming[i];
            if (entity == null) {
                continue;
            }

            String id = item.getId();
            PendingWrite pending = pendingById.get(id);
            SyncRecord baseline = pending == null ? existingById.get(id) : pending.entity;

            if (baseline == null) {
                // 服务端不存在该记录：待插入
                if (pending == null) {
                    pending = new PendingWrite(entity, true);
                    pendingById.put(id, pending);
                } else {
                    pending.entity = entity;
                }
                pending.acceptedIndexes.add(i);
                result.setAccepted(true);
                continue;
            }

            if (!familyId.equals(baseline.getFamilyId())) {
                // 同 ID 记录归属其他家庭，拒绝跨家庭覆盖
                log.warn("同步记录家庭不匹配，id={}，recordFamily={}，pushFamily={}",
                        id, baseline.getFamilyId(), familyId);
                continue;
            }

            int versionCompare = Long.compare(entity.getVersion(), baseline.getVersion());
            if (versionCompare == 0) {
                int timeCompare = Long.compare(item.getUpdatedAt(), toMillis(baseline.getUpdatedAt()));
                if (timeCompare == 0) {
                    // 幂等重复推送：同version同updated_at，视为已同步成功
                    result.setAccepted(true);
                    continue;
                }
                if (timeCompare < 0) {
                    // 服务端记录更新，LWW拒绝覆盖
                    continue;
                }
            } else if (versionCompare < 0) {
                // 服务端版本更高，LWW拒绝覆盖
                continue;
            }

            // 远端版本更高，或同版本且 updated_at 更新：待更新
            if (pending == null) {
                pending = new PendingWrite(entity, false);
                pendingById.put(id, pending);
            } else {
                pending.entity = entity;
            }
            pending.acceptedIndexes.add(i);
            result.setAccepted(true);
        }

        // 4. 批量落库：插入/更新各一次批量请求；某一批失败只回退该批结果，不影响另一批
        List<SyncRecord> toInsert = new ArrayList<>();
        List<SyncRecord> toUpdate = new ArrayList<>();
        for (PendingWrite pending : pendingById.values()) {
            if (pending.insert) {
                toInsert.add(pending.entity);
            } else {
                toUpdate.add(pending.entity);
            }
        }
        if (!toInsert.isEmpty()) {
            try {
                if (!saveBatch(toInsert, BATCH_WRITE_SIZE)) {
                    log.error("同步记录批量插入失败，familyId={}，{}",
                            familyId, batchRange(toInsert));
                    reject(pendingById, results, true);
                }
            } catch (RuntimeException e) {
                log.error("同步记录批量插入异常，familyId={}，{}",
                        familyId, batchRange(toInsert), e);
                throw e;
            }
        }
        if (!toUpdate.isEmpty()) {
            try {
                if (!updateBatchById(toUpdate, BATCH_WRITE_SIZE)) {
                    log.error("同步记录批量更新失败，familyId={}，{}",
                            familyId, batchRange(toUpdate));
                    reject(pendingById, results, false);
                }
            } catch (RuntimeException e) {
                log.error("同步记录批量更新异常，familyId={}，{}",
                        familyId, batchRange(toUpdate), e);
                throw e;
            }
        }

        SyncPushResponse response = new SyncPushResponse();
        response.setTotal(records.size());
        int acceptedCount = 0;
        for (SyncPushItemResult result : results) {
            if (result.isAccepted()) {
                acceptedCount++;
            }
        }
        response.setAccepted(acceptedCount);
        response.setRejected(records.size() - acceptedCount);
        response.setResults(List.of(results));
        return response;
    }

    /**
     * 批量写入日志的区间描述：失败时用于定位涉及的 ID 范围与条数
     */
    private static String batchRange(List<SyncRecord> batch) {
        return "firstId=" + batch.get(0).getId()
                + "，lastId=" + batch.get(batch.size() - 1).getId()
                + "，count=" + batch.size();
    }

    /**
     * 批量写入失败时，仅把该批涉及记录的结果回退为拒绝
     */
    private void reject(Map<String, PendingWrite> pendingById, SyncPushItemResult[] results,
                        boolean insert) {
        for (PendingWrite pending : pendingById.values()) {
            if (pending.insert != insert) {
                continue;
            }
            for (int index : pending.acceptedIndexes) {
                results[index].setAccepted(false);
            }
        }
    }

    @Override
    public SyncPullResponse pull(Long familyId, Long cursorTime, String cursorId, Integer limit, String recordId) {
        SyncPullResponse response = new SyncPullResponse();

        // 精确拉取单条（vault 探测等专项场景）：忽略游标与分页，
        // 家庭归属由 familyId 条件保证（不匹配即空结果）
        if (recordId != null && !recordId.isEmpty()) {
            LambdaQueryWrapper<SyncRecord> wrapper = new LambdaQueryWrapper<>();
            wrapper.eq(SyncRecord::getFamilyId, familyId)
                    .eq(SyncRecord::getId, recordId);
            List<SyncRecord> records = list(wrapper);
            response.setRecords(records.stream().map(this::toPullRecord).toList());
            response.setHasMore(false);
            return response;
        }

        int effectiveLimit = (limit == null || limit <= 0) ? DEFAULT_PULL_LIMIT : Math.min(limit, MAX_PULL_LIMIT);

        LambdaQueryWrapper<SyncRecord> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(SyncRecord::getFamilyId, familyId);
        if (cursorTime != null && cursorId != null) {
            LocalDateTime cursorAt = toLocalDateTime(cursorTime);
            // (updated_at, id) 二元组游标：严格大于游标位置，保证同毫秒记录不漏页
            wrapper.and(w -> w.gt(SyncRecord::getUpdatedAt, cursorAt)
                    .or(sub -> sub.eq(SyncRecord::getUpdatedAt, cursorAt)
                            .gt(SyncRecord::getId, cursorId)));
        }
        wrapper.orderByAsc(SyncRecord::getUpdatedAt)
                .orderByAsc(SyncRecord::getId)
                .last("LIMIT " + (effectiveLimit + 1));

        List<SyncRecord> records = list(wrapper);

        boolean hasMore = records.size() > effectiveLimit;
        if (hasMore) {
            records = records.subList(0, effectiveLimit);
        }
        response.setRecords(records.stream().map(this::toPullRecord).toList());
        response.setHasMore(hasMore);
        if (hasMore && !records.isEmpty()) {
            SyncRecord last = records.get(records.size() - 1);
            response.setNextCursorTime(toMillis(last.getUpdatedAt()));
            response.setNextCursorId(last.getId());
        }
        return response;
    }

    /**
     * 推送DTO -> 实体（base64解码为原始字节）
     */
    private SyncRecord toEntity(Long familyId, SyncPushRecord item) {
        SyncRecord record = new SyncRecord();
        record.setId(item.getId());
        record.setFamilyId(familyId);
        record.setVersion(item.getVersion());
        record.setUpdatedAt(toLocalDateTime(item.getUpdatedAt()));
        record.setDeleted(item.getDeleted());
        record.setNonce(Base64.getDecoder().decode(item.getNonce()));
        record.setCiphertext(Base64.getDecoder().decode(item.getCiphertext()));
        return record;
    }

    /**
     * 实体 -> 拉取DTO（原始字节base64编码传输）
     */
    private SyncPullRecord toPullRecord(SyncRecord record) {
        SyncPullRecord item = new SyncPullRecord();
        item.setId(record.getId());
        item.setVersion(record.getVersion());
        item.setUpdatedAt(toMillis(record.getUpdatedAt()));
        item.setDeleted(record.getDeleted());
        item.setNonce(Base64.getEncoder().encodeToString(record.getNonce()));
        item.setCiphertext(Base64.getEncoder().encodeToString(record.getCiphertext()));
        return item;
    }

    private static LocalDateTime toLocalDateTime(Long epochMillis) {
        return LocalDateTime.ofInstant(Instant.ofEpochMilli(epochMillis), ZoneOffset.UTC);
    }

    private static Long toMillis(LocalDateTime updatedAt) {
        return updatedAt.toInstant(ZoneOffset.UTC).toEpochMilli();
    }

    /**
     * 单个记录 ID 的待写入状态：批量落库前同一 ID 的多次裁决合并为一次写入
     */
    private static final class PendingWrite {

        /**
         * 待写入实体（同批重复 ID 时保留最终胜出内容）
         */
        private SyncRecord entity;

        /**
         * true-待插入，false-待更新
         */
        private final boolean insert;

        /**
         * 该写入覆盖的入参下标（批量失败时用于回退结果）
         */
        private final List<Integer> acceptedIndexes = new ArrayList<>();

        private PendingWrite(SyncRecord entity, boolean insert) {
            this.entity = entity;
            this.insert = insert;
        }
    }
}
