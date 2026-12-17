package cn.cqjszx.wenshu.data.dao;

import androidx.room.Dao;
import androidx.room.Insert;
import androidx.room.OnConflictStrategy;
import androidx.room.Query;

import java.util.List;

import cn.cqjszx.wenshu.data.entity.OutboxEntry;

@Dao
public interface OutboxDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    long insert(OutboxEntry entry);

    @Query("SELECT * FROM sync_outbox ORDER BY createdAt LIMIT :limit")
    List<OutboxEntry> head(int limit);

    @Query("SELECT * FROM sync_outbox WHERE entityType = :type ORDER BY createdAt LIMIT :limit")
    List<OutboxEntry> headByType(String type, int limit);

    @Query("SELECT * FROM sync_outbox ORDER BY id")
    List<OutboxEntry> all();

    @Query("SELECT COUNT(*) FROM sync_outbox")
    int count();

    @Query("SELECT COUNT(*) FROM sync_outbox WHERE entityType = :type")
    int countByType(String type);

    @Query("DELETE FROM sync_outbox WHERE id = :id")
    void delete(long id);

    @Query("UPDATE sync_outbox SET retryCount = retryCount + 1, lastError = :error WHERE id = :id")
    void recordFailure(long id, String error);

    @Query("DELETE FROM sync_outbox WHERE entityType = :type AND localId = :localId")
    void deleteByEntity(String type, long localId);

    @Query("DELETE FROM sync_outbox")
    void clear();
}
