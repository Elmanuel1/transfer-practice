package com.example.transfers.models.currency;

import com.example.transfers.exception.TooManyDecimalsException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import lombok.RequiredArgsConstructor;

/**
 * The currencies we support, each with its number of decimals. Every amount gets the decimals of its currency, because
 * BigDecimal.equals sees 10.5 and 10.50 as different.
 */
@RequiredArgsConstructor
public enum Currency {
    CAD(2),
    EUR(2),
    JPY(0),
    KWD(3),
    USD(2);

    private final int decimals;

    /** Refuses an amount that this currency cannot pay, such as half a yen. */
    public BigDecimal exact(BigDecimal amount) {
        if (amount.stripTrailingZeros().scale() > decimals) {
            throw new TooManyDecimalsException(name(), decimals, amount);
        }
        return amount.setScale(decimals);
    }

    public BigDecimal round(BigDecimal amount, RoundingMode rounding) {
        return amount.setScale(decimals, rounding);
    }
}
