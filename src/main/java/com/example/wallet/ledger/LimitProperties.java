package com.example.wallet.ledger;

import java.math.BigDecimal;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** @param dailyTransfer how many pesos one user can send in a day */
@ConfigurationProperties("wallet.limits")
record LimitProperties(@DefaultValue("50000.00") BigDecimal dailyTransfer) {

}
