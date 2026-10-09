package com.resumeai.guardrail;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class PiiMaskerTest {
    @Test
    void masksPhoneNumbersInCommonFormats() {
        var result = PiiMasker.mask("电话 13812345678，备用 +86 139-1234-5678，座机除外");

        assertThat(result.text()).isEqualTo("电话 [手机号]，备用 [手机号]，座机除外");
        assertThat(result.counts()).containsEntry(PiiMasker.PHONE, 2);
    }

    @Test
    void masksEmailAndLabelledSocialAccountsButKeepsLabels() {
        var result = PiiMasker.mask("邮箱 zhang.san@example.com 微信：zhang_san88 QQ: 12345678");

        assertThat(result.text()).isEqualTo("邮箱 [邮箱] 微信：[社交账号] QQ: [社交账号]");
        assertThat(result.counts()).containsEntry(PiiMasker.EMAIL, 1).containsEntry(PiiMasker.SOCIAL_ACCOUNT, 2);
    }

    @Test
    void masksOnlyIdNumbersWithValidDateAndCheckDigit() {
        assertThat(PiiMasker.isValidIdCard("11010519491231002X")).isTrue();
        assertThat(PiiMasker.isValidIdCard("110105194912310021")).isFalse();
        assertThat(PiiMasker.isValidIdCard("110105194913310029")).isFalse();

        var result = PiiMasker.mask("身份证 11010519491231002X");

        assertThat(result.text()).isEqualTo("身份证 [身份证号]");
        assertThat(result.counts()).containsEntry(PiiMasker.ID_CARD, 1);
    }

    @Test
    void masksOnlyCardNumbersPassingLuhn() {
        assertThat(PiiMasker.passesLuhn("4111111111111111")).isTrue();
        assertThat(PiiMasker.passesLuhn("4111111111111112")).isFalse();

        var result = PiiMasker.mask("卡号 4111111111111111，订单号 4111111111111112");

        assertThat(result.text()).isEqualTo("卡号 [银行卡号]，订单号 4111111111111112");
    }

    @Test
    void keepsTechnicalFactsAndMetricsUntouched() {
        String resume = "Java 17、Spring Boot 3，QPS 从 1000 提升到 1000000，P95 120ms，2021-2024 在某公司任后端工程师";

        var result = PiiMasker.mask(resume);

        assertThat(result.text()).isEqualTo(resume);
        assertThat(result.total()).isZero();
    }
}
