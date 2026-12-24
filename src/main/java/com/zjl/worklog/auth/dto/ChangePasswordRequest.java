package com.zjl.worklog.auth.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import lombok.Data;

@Data
public class ChangePasswordRequest {

    @NotBlank(message = "请输入原密码")
    private String currentPassword;

    @NotBlank(message = "请输入新密码")
    @Pattern(regexp = "^(?=.*[A-Za-z])(?=.*\\d)\\S{8,64}$",
            message = "密码须为8~64位且同时包含字母和数字，不能含空格")
    private String newPassword;

    @NotBlank(message = "请确认新密码")
    private String confirmPassword;
}
