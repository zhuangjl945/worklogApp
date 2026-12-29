package com.zjl.worklog.inspection.mapper;

import com.zjl.worklog.inspection.entity.InspectionRecord;
import com.zjl.worklog.inspection.entity.InspectionRecordItem;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDate;
import java.util.List;

@Mapper
public interface InspectionRecordMapper {

    long count(@Param("dateFrom") LocalDate dateFrom,
               @Param("dateTo") LocalDate dateTo,
               @Param("status") Integer status,
               @Param("userId") Long userId,
               @Param("abnormalOnly") Boolean abnormalOnly);

    List<InspectionRecord> selectPage(@Param("offset") long offset,
                                      @Param("size") long size,
                                      @Param("dateFrom") LocalDate dateFrom,
                                      @Param("dateTo") LocalDate dateTo,
                                      @Param("status") Integer status,
                                      @Param("userId") Long userId,
                                      @Param("abnormalOnly") Boolean abnormalOnly);

    InspectionRecord selectById(@Param("id") Long id);

    InspectionRecord selectByDateAndUser(@Param("inspectDate") LocalDate inspectDate,
                                         @Param("userId") Long userId);

    int insert(InspectionRecord entity);

    /** 只允许改草稿（WHERE status=1），提交后不可再改内容 */
    int updateDraft(@Param("id") Long id,
                    @Param("status") Integer status,
                    @Param("abnormalCount") Integer abnormalCount,
                    @Param("remark") String remark);

    /** 复核：仅已提交且未复核过的单可写入 */
    int review(@Param("id") Long id,
               @Param("reviewerId") Long reviewerId,
               @Param("reviewerName") String reviewerName);

    /** 软删：仅本人草稿 */
    int softDeleteDraft(@Param("id") Long id, @Param("userId") Long userId);

    int deleteItemsByRecordId(@Param("recordId") Long recordId);

    int insertItems(@Param("list") List<InspectionRecordItem> list);

    List<InspectionRecordItem> selectItemsByRecordId(@Param("recordId") Long recordId);

    List<InspectionRecordItem> selectItemsByRecordIds(@Param("ids") List<Long> ids);

    InspectionRecordItem selectItemById(@Param("id") Long id);

    /** 异常项转工单回填：仅本单未转过的异常项可写入（CAS 防并发重复转单） */
    int bindTicket(@Param("itemId") Long itemId,
                   @Param("recordId") Long recordId,
                   @Param("ticketId") Long ticketId);
}