package com.resumeai.jobapplication.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.resumeai.jobapplication.entity.JobApplicationEntity;
import com.resumeai.jobapplication.model.JobApplicationStatus;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;

/** 投递记录数据访问。 */
public interface JobApplicationMapper extends BaseMapper<JobApplicationEntity> {
    /** 状态仍是 from 时才推进到 to；并发请求只有一个能更新成功，其余影响 0 行。 */
    @Update("""
            UPDATE job_applications
            SET status = #{to},
                update_time = #{now}
            WHERE id = #{id}
              AND status = #{from}
            """)
    int advanceStatus(
            @Param("id") Long id,
            @Param("from") JobApplicationStatus from,
            @Param("to") JobApplicationStatus to,
            @Param("now") LocalDateTime now
    );
}
