package com.zjl.worklog.inspection.mapper;

import com.zjl.worklog.inspection.entity.InspectionTemplateGroup;
import com.zjl.worklog.inspection.entity.InspectionTemplateItem;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

@Mapper
public interface InspectionTemplateMapper {

    List<InspectionTemplateGroup> selectGroups();

    InspectionTemplateGroup selectGroupById(@Param("id") Long id);

    int insertGroup(InspectionTemplateGroup entity);

    int updateGroup(InspectionTemplateGroup entity);

    /** groupId 为空查全部；enabledOnly=true 只取启用分组下的启用项（按分组/组内排序） */
    List<InspectionTemplateItem> selectItems(@Param("groupId") Long groupId,
                                             @Param("enabledOnly") boolean enabledOnly);

    InspectionTemplateItem selectItemById(@Param("id") Long id);

    int insertItem(InspectionTemplateItem entity);

    int updateItem(InspectionTemplateItem entity);
}