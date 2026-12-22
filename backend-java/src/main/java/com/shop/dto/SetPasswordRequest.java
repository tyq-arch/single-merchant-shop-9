package com.shop.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

/** 设置登录密码请求（手机号验证码登录后，为尚未设置密码的账号补设密码）。 */
public class SetPasswordRequest {
    @JsonProperty("new_password")
    public String newPassword;
}
