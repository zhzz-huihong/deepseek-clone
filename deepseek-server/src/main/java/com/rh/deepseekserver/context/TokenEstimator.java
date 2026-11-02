package com.rh.deepseekserver.context;

import org.springframework.stereotype.Component;

@Component
public class TokenEstimator {

    /**
     * 生产环境应使用模型兼容的 Token 计算方法，并结合 API 返回的 usage 数据校准
     * @param text
     * @return
     */
    public int estimate(String text) {
        if (text == null || text.isEmpty()) {
            return 0;
        }

        int tokens = 0;

        for (int i = 0; i < text.length();) {
            int cp = text.codePointAt(i);

            if (Character.UnicodeScript.of(cp)
                    == Character.UnicodeScript.HAN) {
                tokens += 2;
            } else {
                tokens += 1;
            }

            i += Character.charCount(cp);
        }

        return tokens;
    }
}