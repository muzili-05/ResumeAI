package com.resumeai.guardrail;

import java.time.DateTimeException;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 发送给外部模型前的个人信息脱敏。
 *
 * <p>只处理规则可以可靠识别的手机号、邮箱、身份证号、银行卡号和带标签的微信/QQ 账号；
 * 姓名、地址、学校、公司不脱敏（无法可靠识别，且学校、公司是分析所需信息）。
 * 身份证号校验出生日期与校验位，银行卡号校验 Luhn，避免把性能指标等长数字误判为个人信息。</p>
 */
public final class PiiMasker {
    public static final String PHONE = "phone";
    public static final String EMAIL = "email";
    public static final String ID_CARD = "id_card";
    public static final String BANK_CARD = "bank_card";
    public static final String SOCIAL_ACCOUNT = "social_account";

    private static final Pattern EMAIL_PATTERN =
            Pattern.compile("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}");
    private static final Pattern ID_CARD_PATTERN =
            Pattern.compile("(?<![0-9A-Za-z])[1-9]\\d{16}[0-9Xx](?![0-9A-Za-z])");
    private static final Pattern BANK_CARD_PATTERN = Pattern.compile("(?<!\\d)\\d{16,19}(?!\\d)");
    private static final Pattern PHONE_PATTERN =
            Pattern.compile("(?<![\\d+])(?:\\+?86[- ]?)?1[3-9]\\d[- ]?\\d{4}[- ]?\\d{4}(?!\\d)");
    private static final Pattern SOCIAL_PATTERN = Pattern.compile(
            "(?i)(微信号?|wechat|weixin|qq)(\\s*(?:号)?\\s*[:：]?\\s*)([A-Za-z][A-Za-z0-9_-]{4,19}|\\d{5,12})");
    private static final int[] ID_WEIGHTS = {7, 9, 10, 5, 8, 4, 2, 1, 6, 3, 7, 9, 10, 5, 8, 4, 2};
    private static final String ID_CHECK_CODES = "10X98765432";

    private PiiMasker() {
    }

    /** 脱敏结果；{@code counts} 只含类型与数量，不包含原文。 */
    public record Result(String text, Map<String, Integer> counts) {
        public int total() {
            return counts.values().stream().mapToInt(Integer::intValue).sum();
        }
    }

    public static Result mask(String text) {
        if (text == null || text.isEmpty()) return new Result(text, Map.of());
        Map<String, Integer> counts = new LinkedHashMap<>();
        // 顺序重要：邮箱含数字，身份证号也是 18 位数字，需先于银行卡号和手机号处理。
        String masked = replace(text, EMAIL_PATTERN, value -> true, "[邮箱]", EMAIL, counts);
        masked = replace(masked, ID_CARD_PATTERN, PiiMasker::isValidIdCard, "[身份证号]", ID_CARD, counts);
        masked = replace(masked, BANK_CARD_PATTERN, PiiMasker::passesLuhn, "[银行卡号]", BANK_CARD, counts);
        masked = replace(masked, PHONE_PATTERN, value -> true, "[手机号]", PHONE, counts);
        masked = maskSocialAccounts(masked, counts);
        return new Result(masked, Map.copyOf(counts));
    }

    private static String replace(String text, Pattern pattern, Predicate<String> accept, String placeholder,
                                  String type, Map<String, Integer> counts) {
        Matcher matcher = pattern.matcher(text);
        StringBuilder result = new StringBuilder();
        while (matcher.find()) {
            String value = matcher.group();
            if (accept.test(value)) {
                matcher.appendReplacement(result, Matcher.quoteReplacement(placeholder));
                counts.merge(type, 1, Integer::sum);
            } else {
                matcher.appendReplacement(result, Matcher.quoteReplacement(value));
            }
        }
        matcher.appendTail(result);
        return result.toString();
    }

    private static String maskSocialAccounts(String text, Map<String, Integer> counts) {
        Matcher matcher = SOCIAL_PATTERN.matcher(text);
        StringBuilder result = new StringBuilder();
        while (matcher.find()) {
            // 保留"微信："等标签，只替换账号本身。
            matcher.appendReplacement(result, Matcher.quoteReplacement(matcher.group(1) + matcher.group(2) + "[社交账号]"));
            counts.merge(SOCIAL_ACCOUNT, 1, Integer::sum);
        }
        matcher.appendTail(result);
        return result.toString();
    }

    static boolean isValidIdCard(String value) {
        try {
            LocalDate.of(Integer.parseInt(value.substring(6, 10)),
                    Integer.parseInt(value.substring(10, 12)),
                    Integer.parseInt(value.substring(12, 14)));
        } catch (DateTimeException exception) {
            return false;
        }
        int sum = 0;
        for (int i = 0; i < 17; i++) sum += (value.charAt(i) - '0') * ID_WEIGHTS[i];
        return Character.toUpperCase(value.charAt(17)) == ID_CHECK_CODES.charAt(sum % 11);
    }

    static boolean passesLuhn(String digits) {
        int sum = 0;
        boolean doubleIt = false;
        for (int i = digits.length() - 1; i >= 0; i--) {
            int digit = digits.charAt(i) - '0';
            if (doubleIt) {
                digit *= 2;
                if (digit > 9) digit -= 9;
            }
            sum += digit;
            doubleIt = !doubleIt;
        }
        return sum % 10 == 0;
    }
}
