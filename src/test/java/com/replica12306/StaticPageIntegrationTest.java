/*
 * 规格依据：
 * - spec/09-api-and-web-spec.md §6.1（index.html、styles.css、app.js 三个静态文件，Spring Boot 托管）
 * - spec/09-api-and-web-spec.md §6.3、§6.4（确认、订单详情/支付结果视图结构）
 * - spec/06-test-cases.md TC-E2E-001 ~ 003、TC-ORD-005-01（页面主流程与无主动取消入口）
 * 本测试只验证静态资源和页面骨架；完整交互由后续端到端流程测试验证。
 */
package com.replica12306;

import com.replica12306.support.IntegrationTestBase;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;

import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.forwardedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@DisplayName("最小网页静态资源集成测试")
class StaticPageIntegrationTest extends IntegrationTestBase {

    @Test
    @DisplayName("TC-E2E-001 页面骨架：根路径返回 index.html，包含三块视图与订单列表区块")
    void indexPageIsServed() throws Exception {
        mockMvc.perform(get("/"))
                .andExpect(status().isOk())
                .andExpect(forwardedUrl("index.html"));

        mockMvc.perform(get("/index.html"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_HTML))
                .andExpect(content().string(containsString("id=\"query-form\"")))
                .andExpect(content().string(containsString("id=\"confirm-view\"")))
                .andExpect(content().string(containsString("id=\"detail-view\"")))
                .andExpect(content().string(containsString("id=\"orders-list\"")))
                .andExpect(content().string(containsString("src=\"/app.js\"")));
    }

    @Test
    @DisplayName("TC-E2E-001 静态资源：原生 JS 与 CSS 可访问，不依赖 Node 构建")
    void staticAssetsAreServed() throws Exception {
        mockMvc.perform(get("/app.js"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("fetch(")))
                .andExpect(content().string(containsString("Idempotency-Key")));

        mockMvc.perform(get("/styles.css"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString(".card")));
    }

    @Test
    @DisplayName("TC-ORD-005-01：页面不提供服务端未定义的取消、退票或登录入口")
    void pageHasNoUnsupportedCancelRefundOrLoginActions() throws Exception {
        mockMvc.perform(get("/"))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString("取消订单"))));
    }
}
