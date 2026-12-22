package com.shop.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

/** 为订单补充/修改收货地址（智能体订单可能未带地址）。 */
public class OrderAddressRequest {
    @JsonProperty("address_id")
    public String addressId;
}
