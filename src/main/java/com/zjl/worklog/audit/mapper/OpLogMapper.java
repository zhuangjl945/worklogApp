package com.zjl.worklog.audit.mapper;

import com.zjl.worklog.audit.entity.OpLogEntity;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDateTime;
import java.util.List;

@Mapper
public interface OpLogMapper {

    int insert(OpLogEntity entity);

    long countPage(@Param("keyword") String keyword,
                   @Param("module") String module,
                   @Param("success") Integer success,
                   @Param("beginTime") LocalDateTime beginTime,
                   @Param("endTime") LocalDateTime endTime);

    List<OpLogEntity> selectPage(@Param("offset") long offset,
                                 @Param("limit") long limit,
                                 @Param("keyword") String keyword,
                                 @Param("module") String module,
                                 @Param("success") Integer success,
                                 @Param("beginTime") LocalDateTime beginTime,
                                 @Param("endTime") LocalDateTime endTime);

    /** 分批清理过期日志，LIMIT 写死在语句里，避免一次大事务长锁 */
    int deleteBefore(@Param("before") LocalDateTime before);
}