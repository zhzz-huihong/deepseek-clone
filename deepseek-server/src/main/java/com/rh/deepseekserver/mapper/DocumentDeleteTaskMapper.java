package com.rh.deepseekserver.mapper;

import com.rh.deepseekserver.entity.DocumentDeleteTask;
import org.apache.ibatis.annotations.*;
import java.util.List;

@Mapper
public interface DocumentDeleteTaskMapper {
    @Insert("""
        INSERT INTO document_delete_task(document_id,user_id,storage_path,status,max_attempts,next_retry_at)
        VALUES(#{documentId},#{userId},#{storagePath},'PENDING',#{maxAttempts},NOW(3))
        """)
    int insert(@Param("documentId") Long documentId, @Param("userId") Long userId,
               @Param("storagePath") String storagePath, @Param("maxAttempts") int maxAttempts);

    @Select("""
        SELECT id,document_id AS documentId,user_id AS userId,storage_path AS storagePath,
               status,attempt_count AS attemptCount,max_attempts AS maxAttempts,
               locked_by AS lockedBy,locked_until AS lockedUntil
        FROM document_delete_task WHERE document_id=#{documentId} AND user_id=#{userId}
        """)
    DocumentDeleteTask findByDocument(@Param("documentId") Long documentId, @Param("userId") Long userId);

    // Must be called inside a MySQL transaction. SKIP LOCKED is supported by MySQL 8.
    @Select("""
        SELECT id,document_id AS documentId,user_id AS userId,storage_path AS storagePath,
               status,attempt_count AS attemptCount,max_attempts AS maxAttempts,
               locked_by AS lockedBy,locked_until AS lockedUntil
        FROM document_delete_task
        WHERE ((status IN ('PENDING','RETRY') AND next_retry_at<=NOW(3))
           OR (status='RUNNING' AND locked_until<NOW(3)))
        ORDER BY next_retry_at,id LIMIT #{limit} FOR UPDATE SKIP LOCKED
        """)
    List<DocumentDeleteTask> lockDue(@Param("limit") int limit);

    @Update("""
        UPDATE document_delete_task SET status='RUNNING', locked_by=#{workerId},
          locked_until=DATE_ADD(NOW(3), INTERVAL #{leaseSeconds} SECOND),
          attempt_count=attempt_count+1
        WHERE id=#{id}
        """)
    int markRunning(@Param("id") Long id, @Param("workerId") String workerId,
                    @Param("leaseSeconds") int leaseSeconds);

    @Update("""
        UPDATE document_delete_task SET status='SUCCEEDED', completed_at=NOW(3),
          locked_by=NULL,locked_until=NULL,last_error=NULL
        WHERE id=#{id} AND status='RUNNING' AND locked_by=#{workerId} AND locked_until>NOW(3)
        """)
    int markSucceeded(@Param("id") Long id, @Param("workerId") String workerId);

    @Update("""
        UPDATE document_delete_task SET status=#{status}, next_retry_at=DATE_ADD(NOW(3), INTERVAL #{delaySeconds} SECOND),
          last_error=#{error}, locked_by=NULL, locked_until=NULL
        WHERE id=#{id} AND status='RUNNING' AND locked_by=#{workerId} AND locked_until>NOW(3)
        """)
    int markFailed(@Param("id") Long id, @Param("workerId") String workerId,
                   @Param("status") String status, @Param("delaySeconds") int delaySeconds,
                   @Param("error") String error);
}
