/*
 * 规格依据：
 * - spec/04-order-spec.md IDM-004（请求指纹决定同键是否同一请求）
 * - spec/10-concurrency-and-test-design.md §2.3、§4（合法 JSON 按字段计算并忽略字段顺序/空白，
 *   无法解析的 JSON 用原始请求体摘要；支付指纹绑定订单 ID）
 */
package com.replica12306.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

@Component
public class RequestFingerprintService {

    private final ObjectMapper objectMapper;

    public RequestFingerprintService(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    public String createFingerprint(String rawBody) {
        return sha256(canonicalBody(rawBody));
    }

    public String payFingerprint(String orderId, String rawBody) {
        return sha256("PAY_ORDER|" + orderId + "|" + canonicalBody(rawBody));
    }

    /**
     * Canonicalizes valid JSON regardless of object field order and insignificant whitespace.
     * Malformed JSON falls back to the raw body because there is no parseable tree.
     */
    private String canonicalBody(String rawBody) {
        if (rawBody == null || rawBody.isBlank()) {
            return "";
        }
        try {
            JsonNode node = objectMapper.readTree(rawBody);
            if (node == null || node.isMissingNode()) {
                return rawBody;
            }
            StringBuilder builder = new StringBuilder();
            appendCanonical(node, builder);
            return builder.toString();
        } catch (JsonProcessingException e) {
            return rawBody;
        }
    }

    private void appendCanonical(JsonNode node, StringBuilder builder) {
        if (node.isObject()) {
            List<Map.Entry<String, JsonNode>> fields = new ArrayList<>();
            Iterator<Map.Entry<String, JsonNode>> iterator = node.fields();
            while (iterator.hasNext()) {
                fields.add(iterator.next());
            }
            fields.sort(Comparator.comparing(Map.Entry::getKey));
            builder.append('{');
            boolean first = true;
            for (Map.Entry<String, JsonNode> field : fields) {
                if (!first) {
                    builder.append(',');
                }
                first = false;
                try {
                    builder.append(objectMapper.writeValueAsString(field.getKey()));
                } catch (JsonProcessingException e) {
                    throw new IllegalStateException("Could not serialize JSON field name", e);
                }
                builder.append(':');
                appendCanonical(field.getValue(), builder);
            }
            builder.append('}');
        } else if (node.isArray()) {
            builder.append('[');
            for (int i = 0; i < node.size(); i++) {
                if (i > 0) {
                    builder.append(',');
                }
                appendCanonical(node.get(i), builder);
            }
            builder.append(']');
        } else {
            builder.append(node.toString());
        }
    }

    private String sha256(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is not available", e);
        }
    }
}
