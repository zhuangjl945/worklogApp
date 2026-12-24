package com.zjl.worklog.audit.mapper;

import com.zjl.worklog.audit.entity.LoginLogEntity;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDateTime;
import java.util.List;

@Mapper
public interface LoginLogMapper {

    int insert(LoginLogEntity entity);

    long countPage(@Param("keyword") String keyword,
                   @Param("success") Integer success,
                   @Param("beginTime") LocalDateTime beginTime,
                   @Param("endTime") LocalDateTime endTime);

    List<LoginLogEntity> selectPage(@Param("offset") long offset,
                                    @Param("limit") long limit,
                                    @Param("keyword") String keyword,
                                    @Param("success") Integer success,
                                    @Param("beginTime") LocalDateTime beginTime,
                                    @Param("endTime") LocalDateTime endTime);

    int deleteBefore(@Param("before") LocalDateTime before);
}