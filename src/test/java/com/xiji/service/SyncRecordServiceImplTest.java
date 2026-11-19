package com.xiji.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.xiji.entity.domain.SyncRecord;
import com.xiji.entity.dto.request.SyncPushRecord;
import com.xiji.entity.dto.response.SyncPullRecord;
import com.xiji.entity.dto.response.SyncPullResponse;
import com.xiji.entity.dto.response.SyncPushItemResult;
import com.xiji.entity.dto.response.SyncPushResponse;
import com.xiji.mapper.SyncRecordMapper;
import com.xiji.service.impl.SyncRecordServiceImpl;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.slf4j.LoggerFactory;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collection;
import java.util.List;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * SyncRecordServiceImpl测试：推送幂等与LWW仲裁（含墓碑不复活、跨家庭拒绝、批量写入）、
 * (updated_at,id) 游标拉取分页与密文base64/毫秒时间戳映射。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class SyncRecordServiceImplTest {

    @Mock
    private SyncRecordMapper syncRecordMapper;

    private RecordingSyncRecordService syncRecordService;

    /**
     * 记录批量写入调用的测试替身：避免依赖 Spring 上下文中的 SqlSessionFactory。
     * 按传入的批大小模拟真实实现的切块 flush（每满一批提交一次），并记录批大小，
     * 用于验证同步服务显式指定批大小而非依赖 MyBatis-Plus 默认值。
     */
    private static class RecordingSyncRecordService extends SyncRecordServiceImpl {

        private final List<SyncRecord> inserted = new ArrayList<>();
        private final List<SyncRecord> updated = new ArrayList<>();
        private final List<Integer> insertBatchSizes = new ArrayList<>();
        private final List<Integer> updateBatchSizes = new ArrayList<>();
        private final List<Integer> insertFlushSizes = new ArrayList<>();
        private final List<Integer> updateFlushSizes = new ArrayList<>();
        private int insertCalls;
        private int updateCalls;
        private boolean insertOk = true;
        private boolean updateOk = true;
        private RuntimeException insertFailure;
        private RuntimeException updateFailure;

        @Override
        public boolean saveBatch(Collection<SyncRecord> entityList, int batchSize) {
            insertCalls++;
            insertBatchSizes.add(batchSize);
            List<SyncRecord> list = new ArrayList<>(entityList);
            for (int i = 0; i < list.size(); i += batchSize) {
                List<SyncRecord> chunk = list.subList(i, Math.min(i + batchSize, list.size()));
                insertFlushSizes.add(chunk.size());
                inserted.addAll(chunk);
            }
            if (insertFailure != null) {
                throw insertFailure;
            }
            return insertOk;
        }

        @Override
        public boolean updateBatchById(Collection<SyncRecord> entityList, int batchSize) {
            updateCalls++;
            updateBatchSizes.add(batchSize);
            List<SyncRecord> list = new ArrayList<>(entityList);
            for (int i = 0; i < list.size(); i += batchSize) {
                List<SyncRecord> chunk = list.subList(i, Math.min(i + batchSize, list.size()));
                updateFlushSizes.add(chunk.size());
                updated.addAll(chunk);
            }
            if (updateFailure != null) {
                throw updateFailure;
            }
            return updateOk;
        }
    }

    @BeforeAll
    static void initTableInfo() {
        // 无Spring上下文时初始化MP实体元数据，否则LambdaQueryWrapper无法解析列名
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""), SyncRecord.class);
    }

    @BeforeEach
    void setUp() {
        syncRecordService = new RecordingSyncRecordService();
        ReflectionTestUtils.setField(syncRecordService, "baseMapper", syncRecordMapper);
    }

    private SyncRecord existing(String id, Long familyId, long version, long updatedAtMillis, int deleted) {
        SyncRecord record = new SyncRecord();
        record.setId(id);
        record.setFamilyId(familyId);
        record.setVersion(version);
        record.setUpdatedAt(LocalDateTime.ofInstant(Instant.ofEpochMilli(updatedAtMillis), ZoneOffset.UTC));
        record.setDeleted(deleted);
        record.setNonce(new byte[]{1});
        record.setCiphertext(new byte[]{2});
        return record;
    }

    private SyncPushRecord pushItem(String id, long version, long updatedAtMillis, int deleted) {
        SyncPushRecord item = new SyncPushRecord();
        item.setId(id);
        item.setVersion(version);
        item.setUpdatedAt(updatedAtMillis);
        item.setDeleted(deleted);
        item.setNonce(Base64.getEncoder().encodeToString(new byte[]{1, 2, 3}));
        item.setCiphertext(Base64.getEncoder().encodeToString(new byte[]{4, 5, 6}));
        return item;
    }

    // ========== push：幂等与LWW仲裁 ==========

    @Test
    void push_newRecord_insertsAndAccepted() {
        when(syncRecordMapper.selectList(any())).thenReturn(List.of());

        SyncPushResponse response = syncRecordService.push(1L, List.of(pushItem("r1", 1, 1000, 0)));

        assertEquals(1, response.getTotal());
        assertEquals(1, response.getAccepted());
        assertEquals(0, response.getRejected());
        assertTrue(response.getResults().get(0).isAccepted());
        assertEquals(1, syncRecordService.insertCalls);
        assertEquals(1, syncRecordService.inserted.size());
        assertEquals("r1", syncRecordService.inserted.get(0).getId());
        assertEquals(0, syncRecordService.updateCalls);
    }

    @Test
    void push_idempotentDuplicate_sameVersionSameUpdatedAt_acceptedWithoutWrite() {
        when(syncRecordMapper.selectList(any()))
                .thenReturn(List.of(existing("r1", 1L, 2, 1000, 0)));

        SyncPushResponse response = syncRecordService.push(1L, List.of(pushItem("r1", 2, 1000, 0)));

        assertTrue(response.getResults().get(0).isAccepted());
        assertEquals(0, syncRecordService.insertCalls);
        assertEquals(0, syncRecordService.updateCalls);
    }

    @Test
    void push_higherVersion_overwrites() {
        when(syncRecordMapper.selectList(any()))
                .thenReturn(List.of(existing("r1", 1L, 2, 1000, 0)));

        SyncPushResponse response = syncRecordService.push(1L, List.of(pushItem("r1", 3, 2000, 0)));

        assertTrue(response.getResults().get(0).isAccepted());
        assertEquals(1, syncRecordService.updateCalls);
        assertEquals(1, syncRecordService.updated.size());
        assertEquals(3L, syncRecordService.updated.get(0).getVersion());
        assertEquals(0, syncRecordService.insertCalls);
    }

    @Test
    void push_lowerVersion_lwwRejected() {
        when(syncRecordMapper.selectList(any()))
                .thenReturn(List.of(existing("r1", 1L, 3, 2000, 0)));

        SyncPushResponse response = syncRecordService.push(1L, List.of(pushItem("r1", 2, 5000, 0)));

        assertFalse(response.getResults().get(0).isAccepted());
        assertEquals(0, syncRecordService.insertCalls);
        assertEquals(0, syncRecordService.updateCalls);
    }

    @Test
    void push_sameVersionNewerUpdatedAt_overwrites() {
        when(syncRecordMapper.selectList(any()))
                .thenReturn(List.of(existing("r1", 1L, 2, 1000, 0)));

        SyncPushResponse response = syncRecordService.push(1L, List.of(pushItem("r1", 2, 2000, 0)));

        assertTrue(response.getResults().get(0).isAccepted());
        assertEquals(1, syncRecordService.updateCalls);
    }

    @Test
    void push_sameVersionOlderUpdatedAt_lwwRejected() {
        when(syncRecordMapper.selectList(any()))
                .thenReturn(List.of(existing("r1", 1L, 2, 2000, 0)));

        SyncPushResponse response = syncRecordService.push(1L, List.of(pushItem("r1", 2, 1000, 0)));

        assertFalse(response.getResults().get(0).isAccepted());
        assertEquals(0, syncRecordService.updateCalls);
    }

    @Test
    void push_tombstoneHigherVersion_wins() {
        // 设备A删除（墓碑v3）胜过服务端现存编辑（v2）
        when(syncRecordMapper.selectList(any()))
                .thenReturn(List.of(existing("r1", 1L, 2, 1000, 0)));

        SyncPushResponse response = syncRecordService.push(1L, List.of(pushItem("r1", 3, 2000, 1)));

        assertTrue(response.getResults().get(0).isAccepted());
        assertEquals(1, syncRecordService.updated.size());
        assertEquals(1, syncRecordService.updated.get(0).getDeleted());
    }

    @Test
    void push_staleEditAfterTombstone_notRevived() {
        // 服务端已是墓碑（v3），离线旧编辑（v2）后到，墓碑不复活
        when(syncRecordMapper.selectList(any()))
                .thenReturn(List.of(existing("r1", 1L, 3, 2000, 1)));

        SyncPushResponse response = syncRecordService.push(1L, List.of(pushItem("r1", 2, 5000, 0)));

        assertFalse(response.getResults().get(0).isAccepted());
        assertEquals(0, syncRecordService.insertCalls);
        assertEquals(0, syncRecordService.updateCalls);
    }

    @Test
    void push_crossFamilyRecord_rejectedWithoutWrite() {
        // 同ID记录归属其他家庭，拒绝跨家庭覆盖
        when(syncRecordMapper.selectList(any()))
                .thenReturn(List.of(existing("r1", 2L, 1, 1000, 0)));

        SyncPushResponse response = syncRecordService.push(1L, List.of(pushItem("r1", 2, 2000, 0)));

        assertFalse(response.getResults().get(0).isAccepted());
        assertEquals(0, syncRecordService.insertCalls);
        assertEquals(0, syncRecordService.updateCalls);
    }

    @Test
    void push_invalidBase64_rejected() {
        SyncPushRecord item = pushItem("r1", 1, 1000, 0);
        item.setNonce("@@@非法@@@");

        SyncPushResponse response = syncRecordService.push(1L, List.of(item));

        assertEquals(1, response.getRejected());
        assertFalse(response.getResults().get(0).isAccepted());
        verify(syncRecordMapper, never()).selectList(any());
        assertEquals(0, syncRecordService.insertCalls);
    }

    @Test
    void push_mixedBatch_perRecordArbitration() {
        when(syncRecordMapper.selectList(any())).thenReturn(List.of(
                existing("r1", 1L, 2, 1000, 0)));

        // r1低version被拒、r2新记录被收
        SyncPushResponse response = syncRecordService.push(1L,
                List.of(pushItem("r1", 1, 5000, 0), pushItem("r2", 1, 1000, 0)));

        assertEquals(2, response.getTotal());
        assertEquals(1, response.getAccepted());
        assertEquals(1, response.getRejected());
        assertFalse(response.getResults().get(0).isAccepted());
        assertTrue(response.getResults().get(1).isAccepted());
        assertEquals(1, syncRecordService.insertCalls);
        assertEquals("r2", syncRecordService.inserted.get(0).getId());
        assertEquals(0, syncRecordService.updateCalls);
    }

    // ========== push：批量写入与部分拒绝 ==========

    @Test
    void push_500Records_singleQueryAndSingleBatchPerCategory() {
        List<SyncPushRecord> batch = new ArrayList<>();
        List<SyncRecord> stored = new ArrayList<>();
        for (int i = 0; i < 500; i++) {
            String id = String.format("r%03d", i);
            batch.add(pushItem(id, 2, 2000, 0));
            if (i % 2 == 0) {
                stored.add(existing(id, 1L, 1, 1000, 0));
            }
        }
        when(syncRecordMapper.selectList(any())).thenReturn(stored);

        SyncPushResponse response = syncRecordService.push(1L, batch);

        assertEquals(500, response.getTotal());
        assertEquals(500, response.getAccepted());
        assertEquals(0, response.getRejected());
        assertEquals(500, response.getResults().size());
        // 存量查询与写入各一次批量调用，而非 500 次单条查询 + 500 次单条写入
        verify(syncRecordMapper, times(1)).selectList(any());
        assertEquals(1, syncRecordService.insertCalls);
        assertEquals(250, syncRecordService.inserted.size());
        assertEquals(1, syncRecordService.updateCalls);
        assertEquals(250, syncRecordService.updated.size());

        ArgumentCaptor<LambdaQueryWrapper<SyncRecord>> captor = ArgumentCaptor.forClass(LambdaQueryWrapper.class);
        verify(syncRecordMapper).selectList(captor.capture());
        String sqlSelect = captor.getValue().getSqlSelect();
        assertTrue(sqlSelect.contains("id"));
        assertTrue(sqlSelect.contains("family_id"));
        assertTrue(sqlSelect.contains("version"));
        assertTrue(sqlSelect.contains("updated_at"));
        assertFalse(sqlSelect.contains("nonce"));
        assertFalse(sqlSelect.contains("ciphertext"));
        assertTrue(captor.getValue().getSqlSegment().contains("id IN"));
    }

    @Test
    void push_partialRejection_otherRecordsAcceptedInOriginalOrder() {
        when(syncRecordMapper.selectList(any())).thenReturn(List.of(
                existing("r1", 1L, 5, 5000, 0),
                existing("r3", 2L, 1, 1000, 0)));

        SyncPushResponse response = syncRecordService.push(1L, List.of(
                pushItem("r1", 1, 9000, 0),
                pushItem("r2", 1, 1000, 0),
                pushItem("r3", 9, 9000, 0)));

        assertEquals(3, response.getTotal());
        assertEquals(1, response.getAccepted());
        assertEquals(2, response.getRejected());
        assertEquals(List.of("r1", "r2", "r3"),
                response.getResults().stream().map(SyncPushItemResult::getId).toList());
        assertFalse(response.getResults().get(0).isAccepted());
        assertTrue(response.getResults().get(1).isAccepted());
        assertFalse(response.getResults().get(2).isAccepted());
        assertEquals(1, syncRecordService.inserted.size());
        assertEquals("r2", syncRecordService.inserted.get(0).getId());
        assertTrue(syncRecordService.updated.isEmpty());
    }

    @Test
    void push_repeatedPush_idempotentWithoutExtraWrite() {
        when(syncRecordMapper.selectList(any()))
                .thenReturn(List.of())
                .thenReturn(List.of(existing("r1", 1L, 1, 1000, 0)));

        SyncPushResponse first = syncRecordService.push(1L, List.of(pushItem("r1", 1, 1000, 0)));
        SyncPushResponse second = syncRecordService.push(1L, List.of(pushItem("r1", 1, 1000, 0)));

        assertTrue(first.getResults().get(0).isAccepted());
        assertTrue(second.getResults().get(0).isAccepted());
        assertEquals(1, syncRecordService.insertCalls);
        assertEquals(1, syncRecordService.inserted.size());
        assertEquals(0, syncRecordService.updateCalls);
    }

    @Test
    void push_duplicateIdInSameBatch_collapsesToFinalWinner() {
        when(syncRecordMapper.selectList(any())).thenReturn(List.of());

        SyncPushResponse response = syncRecordService.push(1L, List.of(
                pushItem("r1", 1, 1000, 0),
                pushItem("r1", 3, 3000, 1)));

        assertTrue(response.getResults().get(0).isAccepted());
        assertTrue(response.getResults().get(1).isAccepted());
        assertEquals(1, syncRecordService.insertCalls);
        assertEquals(1, syncRecordService.inserted.size());
        assertEquals(3L, syncRecordService.inserted.get(0).getVersion());
        assertEquals(1, syncRecordService.inserted.get(0).getDeleted());
        assertEquals(0, syncRecordService.updateCalls);
    }

    @Test
    void push_batchWriteFailure_marksAffectedRecordsRejectedOnly() {
        when(syncRecordMapper.selectList(any())).thenReturn(List.of());
        syncRecordService.insertOk = false;

        SyncPushResponse response = syncRecordService.push(1L, List.of(pushItem("r1", 1, 1000, 0)));

        assertEquals(0, response.getAccepted());
        assertEquals(1, response.getRejected());
        assertFalse(response.getResults().get(0).isAccepted());
    }

    @Test
    void push_writeBatch_explicitBatchSizeAndSplitsByIt() {
        // 单次请求 500 条上限由 DTO 校验保证；此用例直接调 service，
        // 验证写入层按显式批大小（500）切块 flush，而非依赖 MP 默认的 1000
        int total = 1200;
        List<SyncPushRecord> batch = new ArrayList<>();
        for (int i = 0; i < total; i++) {
            batch.add(pushItem(String.format("r%04d", i), 1, 1000, 0));
        }
        when(syncRecordMapper.selectList(any())).thenReturn(List.of());

        SyncPushResponse response = syncRecordService.push(1L, batch);

        assertEquals(total, response.getAccepted());
        assertEquals(List.of(500), syncRecordService.insertBatchSizes);
        assertEquals(List.of(500, 500, 200), syncRecordService.insertFlushSizes);
        assertEquals(total, syncRecordService.inserted.size());
        assertEquals(0, syncRecordService.updateCalls);
    }

    @Test
    void push_batchInsertFailure_logsBatchRange() {
        when(syncRecordMapper.selectList(any())).thenReturn(List.of());
        syncRecordService.insertOk = false;

        String logged = captureErrorLog(() -> syncRecordService.push(1L,
                List.of(pushItem("r1", 1, 1000, 0), pushItem("r2", 1, 1000, 0))));

        assertTrue(logged.contains("firstId=r1"));
        assertTrue(logged.contains("lastId=r2"));
        assertTrue(logged.contains("count=2"));
    }

    @Test
    void push_batchUpdateException_logsBatchRangeAndRethrows() {
        when(syncRecordMapper.selectList(any())).thenReturn(List.of(
                existing("r1", 1L, 1, 1000, 0),
                existing("r2", 1L, 1, 1000, 0)));
        syncRecordService.updateFailure = new RuntimeException("update failed");

        Logger logger = (Logger) LoggerFactory.getLogger(SyncRecordServiceImpl.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        RuntimeException thrown;
        try {
            thrown = assertThrows(RuntimeException.class, () -> syncRecordService.push(1L,
                    List.of(pushItem("r1", 2, 2000, 0), pushItem("r2", 2, 2000, 0))));
        } finally {
            logger.detachAppender(appender);
        }

        assertEquals("update failed", thrown.getMessage());
        String logged = appender.list.stream()
                .map(ILoggingEvent::getFormattedMessage)
                .collect(Collectors.joining("\n"));
        assertTrue(logged.contains("firstId=r1"));
        assertTrue(logged.contains("lastId=r2"));
        assertTrue(logged.contains("count=2"));
    }

    /**
     * 捕获 SyncRecordServiceImpl 的 ERROR 日志文本（校验批量失败时的区间信息）
     */
    private static String captureErrorLog(Runnable action) {
        Logger logger = (Logger) LoggerFactory.getLogger(SyncRecordServiceImpl.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            action.run();
        } finally {
            logger.detachAppender(appender);
        }
        return appender.list.stream()
                .map(ILoggingEvent::getFormattedMessage)
                .collect(Collectors.joining("\n"));
    }

    @Test
    void push_responseJson_matchesLegacyContract() throws Exception {
        when(syncRecordMapper.selectList(any())).thenReturn(List.of(
                existing("b", 1L, 3, 2000, 0),
                existing("c", 1L, 2, 1000, 0),
                existing("d", 2L, 1, 1000, 0),
                existing("e", 1L, 2, 1000, 0)));

        SyncPushResponse response = syncRecordService.push(1L, List.of(
                pushItem("a", 1, 1000, 0),
                pushItem("b", 2, 9000, 0),
                pushItem("c", 2, 1000, 0),
                pushItem("d", 5, 9000, 0),
                pushItem("e", 3, 1500, 0)));

        String json = new ObjectMapper().writeValueAsString(response);
        assertEquals("{\"total\":5,\"accepted\":3,\"rejected\":2,\"results\":["
                + "{\"id\":\"a\",\"accepted\":true},"
                + "{\"id\":\"b\",\"accepted\":false},"
                + "{\"id\":\"c\",\"accepted\":true},"
                + "{\"id\":\"d\",\"accepted\":false},"
                + "{\"id\":\"e\",\"accepted\":true}]}", json);
    }

    // ========== pull：游标分页与映射 ==========

    @Test
    void pull_full_noCursor_queriesFromStart() {
        when(syncRecordMapper.selectList(any())).thenReturn(List.of(
                existing("r1", 1L, 1, 1000, 0)));

        SyncPullResponse response = syncRecordService.pull(1L, null, null, null, null);

        assertEquals(1, response.getRecords().size());
        assertFalse(response.isHasMore());
        assertNull(response.getNextCursorTime());
        assertNull(response.getNextCursorId());
        ArgumentCaptor<LambdaQueryWrapper<SyncRecord>> captor = ArgumentCaptor.forClass(LambdaQueryWrapper.class);
        verify(syncRecordMapper).selectList(captor.capture());
        String sql = captor.getValue().getSqlSegment();
        assertTrue(sql.contains("family_id"));
        assertTrue(sql.contains("LIMIT 201"));
    }

    @Test
    void pull_withCursor_buildsTupleCondition() {
        when(syncRecordMapper.selectList(any())).thenReturn(List.of());

        syncRecordService.pull(1L, 5000L, "abc", 50, null);

        ArgumentCaptor<LambdaQueryWrapper<SyncRecord>> captor = ArgumentCaptor.forClass(LambdaQueryWrapper.class);
        verify(syncRecordMapper).selectList(captor.capture());
        String sql = captor.getValue().getSqlSegment();
        // (updated_at > ? OR (updated_at = ? AND id > ?))
        assertTrue(sql.contains("updated_at"));
        assertTrue(sql.contains("OR"));
        assertTrue(sql.contains("id"));
        assertTrue(sql.contains("LIMIT 51"));
    }

    @Test
    void pull_moreRecords_setsNextCursorAndTrimsPage() {
        when(syncRecordMapper.selectList(any())).thenReturn(List.of(
                existing("r1", 1L, 1, 1000, 0),
                existing("r2", 1L, 2, 2000, 0),
                existing("r3", 1L, 3, 3000, 1)));

        SyncPullResponse response = syncRecordService.pull(1L, null, null, 2, null);

        assertTrue(response.isHasMore());
        assertEquals(2, response.getRecords().size());
        assertEquals(2000L, response.getNextCursorTime());
        assertEquals("r2", response.getNextCursorId());
        // 墓碑记录正常返回（deleted=1 参与同步）
        assertEquals(0, response.getRecords().get(0).getDeleted());
    }

    @Test
    void pull_lastPage_noMore_noNextCursor() {
        when(syncRecordMapper.selectList(any())).thenReturn(List.of(
                existing("r1", 1L, 1, 1000, 0),
                existing("r2", 1L, 2, 2000, 0)));

        SyncPullResponse response = syncRecordService.pull(1L, null, null, 2, null);

        assertFalse(response.isHasMore());
        assertNull(response.getNextCursorTime());
        assertNull(response.getNextCursorId());
        assertEquals(2, response.getRecords().size());
    }

    @Test
    void pull_mapsBase64AndMillisRoundTrip() {
        SyncRecord record = existing("r1", 1L, 7, 1698163200123L, 1);
        byte[] nonce = {10, 20, 30};
        byte[] ciphertext = {40, 50, 60, 70};
        record.setNonce(nonce);
        record.setCiphertext(ciphertext);
        when(syncRecordMapper.selectList(any())).thenReturn(List.of(record));

        SyncPullResponse response = syncRecordService.pull(1L, null, null, 10, null);

        SyncPullRecord item = response.getRecords().get(0);
        assertEquals("r1", item.getId());
        assertEquals(7L, item.getVersion());
        assertEquals(1698163200123L, item.getUpdatedAt());
        assertEquals(1, item.getDeleted());
        assertEquals(Base64.getEncoder().encodeToString(nonce), item.getNonce());
        assertEquals(Base64.getEncoder().encodeToString(ciphertext), item.getCiphertext());
    }

    // ========== pull：recordId 精确拉取（vault 探测）与 limit 上限 ==========

    @Test
    void pull_byRecordId_buildsExactConditionIgnoringCursorAndLimit() {
        when(syncRecordMapper.selectList(any())).thenReturn(List.of(
                existing("vault-u1", 1L, 3, 1, 0)));

        SyncPullResponse response =
                syncRecordService.pull(1L, 9999L, "zzz", 5000, "vault-u1");

        assertEquals(1, response.getRecords().size());
        assertEquals("vault-u1", response.getRecords().get(0).getId());
        assertFalse(response.isHasMore());
        assertNull(response.getNextCursorTime());
        ArgumentCaptor<LambdaQueryWrapper<SyncRecord>> captor = ArgumentCaptor.forClass(LambdaQueryWrapper.class);
        verify(syncRecordMapper).selectList(captor.capture());
        String sql = captor.getValue().getSqlSegment();
        // 双条件：家庭归属 + 精确 id；无游标元组、无 LIMIT 分页
        assertTrue(sql.contains("family_id"));
        assertTrue(sql.contains("id"));
        assertFalse(sql.contains("OR"));
        assertFalse(sql.contains("LIMIT"));
    }

    @Test
    void pull_byRecordId_notFound_returnsEmpty() {
        when(syncRecordMapper.selectList(any())).thenReturn(List.of());

        SyncPullResponse response =
                syncRecordService.pull(1L, null, null, null, "vault-none");

        assertTrue(response.getRecords().isEmpty());
        assertFalse(response.isHasMore());
    }

    @Test
    void pull_limitAboveMax_clampedTo2000() {
        when(syncRecordMapper.selectList(any())).thenReturn(List.of());

        syncRecordService.pull(1L, null, null, 99999, null);

        ArgumentCaptor<LambdaQueryWrapper<SyncRecord>> captor = ArgumentCaptor.forClass(LambdaQueryWrapper.class);
        verify(syncRecordMapper).selectList(captor.capture());
        String sql = captor.getValue().getSqlSegment();
        assertTrue(sql.contains("LIMIT 2001"));
    }
}
