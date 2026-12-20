package com.example.wallet.cashout;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** @param cashOutCodes how many codes one customer can ask for in 15 minutes */
@ConfigurationProperties("wallet.limits")
record CashOutLimitProperties(@DefaultValue("10") int cashOutCodes) {

}
