package com.secureclipboard.service;

import com.secureclipboard.config.AppProperties;
import com.secureclipboard.domain.*;
import com.secureclipboard.repository.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;

@Service
public class CleanupService {

    private static final Logger log = LoggerFactory.getLogger(CleanupService.class);

    private final ClipboardRepository clipboardRepo;
    private final ClipboardTextSnapshotRepository textRepo;
    private final ClipboardFileRepository fileRepo;
    private final ChunkTransferRepository transferRepo;
    private final DeviceSessionManager sessionManager;
    private final RedisChunkStore chunkStore;
    private final AppProperties appProps;
    private final ErrorLogService errorLogService;

    public CleanupService(ClipboardRepository clipboardRepo,
                          ClipboardTextSnapshotRepository textRepo,
                          ClipboardFileRepository fileRepo,
                          ChunkTransferRepository transferRepo,
                          DeviceSessionManager sessionManager,
                          RedisChunkStore chunkStore,
                          AppProperties appProps,
                          ErrorLogService errorLogService) {
        this.clipboardRepo = clipboardRepo;
        this.textRepo = textRepo;
        this.fileRepo = fileRepo;
        this.transferRepo = transferRepo;
        this.sessionManager = sessionManager;
        this.chunkStore = chunkStore;
        this.appProps = appProps;
        this.errorLogService = errorLogService;
    }

    @Scheduled(fixedDelayString = "${app.cleanup.interval-seconds:300}000")
    @Transactional
    public void cleanupExpiredClipboards() {
        try {
            List<Clipboard> expired = clipboardRepo.findByStatusAndExpiresAtBefore(
                ClipboardStatus.ACTIVE, Instant.now());

            for (Clipboard clipboard : expired) {
                log.info("Cleaning up expired clipboard: {}", clipboard.getClipboardCode());
                Long clipId = clipboard.getId();
                clipboard.setTextSnapshot(null);
                clipboard.setStatus(ClipboardStatus.EXPIRED);
                clipboardRepo.saveAndFlush(clipboard);

                // Clean up Redis chunks for any active transfers
                cleanupTransferChunks(clipId);

                transferRepo.deleteByClipboardId(clipId);
                fileRepo.deleteByClipboardId(clipId);
                textRepo.deleteByClipboardId(clipId);
                sessionManager.removeRoom(clipboard.getClipboardCode());
            }

            if (!expired.isEmpty()) {
                log.info("Cleaned up {} expired clipboards", expired.size());
            }
        } catch (RuntimeException e) {
            log.error("Failed to clean up expired clipboards", e);
            recordError(e, "Scheduled task: cleanupExpiredClipboards");
            throw e;
        }
    }

    @Scheduled(fixedDelayString = "${app.cleanup.interval-seconds:300}000")
    @Transactional
    public void purgeDeletedClipboards() {
        try {
            if (!appProps.getCleanup().isHardDeleteEnabled()) {
                return;
            }

            int delayHours = appProps.getCleanup().getHardDeleteDelayHours();
            Instant cutoff = Instant.now().minus(delayHours, ChronoUnit.HOURS);

            List<Clipboard> eligible = clipboardRepo.findByStatusInAndExpiresAtBefore(
                List.of(ClipboardStatus.DELETED, ClipboardStatus.EXPIRED), cutoff);

            if (eligible.isEmpty()) {
                return;
            }

            log.info("Hard-delete cleanup: found {} eligible clipboards", eligible.size());

            int purged = 0;
            for (Clipboard clipboard : eligible) {
                Long clipId = clipboard.getId();
                String code = clipboard.getClipboardCode();

                cleanupTransferChunks(clipId);

                transferRepo.deleteByClipboardId(clipId);
                fileRepo.deleteByClipboardId(clipId);
                textRepo.deleteByClipboardId(clipId);
                clipboardRepo.delete(clipboard);
                purged++;
                log.debug("Hard-deleted clipboard: {}", code);
            }

            log.info("Hard-delete cleanup: purged {}/{} clipboards", purged, eligible.size());
        } catch (RuntimeException e) {
            log.error("Failed to purge deleted clipboards", e);
            recordError(e, "Scheduled task: purgeDeletedClipboards");
            throw e;
        }
    }

    @Scheduled(fixedDelayString = "${app.cleanup.interval-seconds:300}000")
    @Transactional
    public void cleanupExpiredTransfers() {
        try {
            List<TransferStatus> activeStatuses = List.of(
                TransferStatus.PENDING, TransferStatus.AWAITING_CHUNK,
                TransferStatus.CHUNK_READY, TransferStatus.IN_PROGRESS
            );

            List<ChunkTransfer> expired = transferRepo.findByStatusInAndExpiresAtBefore(
                activeStatuses, Instant.now());

            for (ChunkTransfer transfer : expired) {
                log.info("Cleaning up expired transfer: {}", transfer.getTransferCode());
                transfer.setStatus(TransferStatus.FAILED);
                transfer.setTempChunkNo(null);
                transferRepo.save(transfer);

                // Clean up any remaining chunks in Redis
                chunkStore.deleteAll(transfer.getTransferCode());
            }
        } catch (RuntimeException e) {
            log.error("Failed to clean up expired transfers", e);
            recordError(e, "Scheduled task: cleanupExpiredTransfers");
            throw e;
        }
    }

    /**
     * Clean up Redis chunks for all transfers belonging to a clipboard.
     */
    private void cleanupTransferChunks(Long clipboardId) {
        List<ChunkTransfer> transfers = transferRepo.findByClipboardId(clipboardId);
        for (ChunkTransfer transfer : transfers) {
            chunkStore.deleteAll(transfer.getTransferCode());
        }
    }

    private void recordError(Exception exception, String context) {
        try {
            errorLogService.record(exception, null, context);
        } catch (Exception loggingException) {
            log.error("Failed to persist cleanup error log: {}", context, loggingException);
        }
    }
}
