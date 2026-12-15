package com.backend.dao.mapper;

import com.backend.entity.Registration;
import com.backend.vo.RegistrationDetail;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface RegistrationMapper extends BaseMapper<Registration> {

    RegistrationDetail getRegistrationDetailById(Long registrationId);

    @Select("""
            SELECT EXISTS (
                SELECT 1 FROM registration
                WHERE activity_id = #{activityId} AND user_id = #{userId} AND active_guard = 1
            )
            """)
    boolean hasActiveRegistration(@Param("activityId") Long activityId, @Param("userId") Long userId);
}
