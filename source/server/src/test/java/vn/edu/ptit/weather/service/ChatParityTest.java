package vn.edu.ptit.weather.service;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;
import vn.edu.ptit.weather.entity.*;
import vn.edu.ptit.weather.exception.ApiException;

/** Covers the chatbot pieces that must behave correctly without calling Gemini. */
class ChatParityTest {
  private final ObjectMapper json = new ObjectMapper();

  // --- Rate limiting ---

  @Test
  void allowsUpToTheLimitThenRejects() {
    var limiter = new ChatRateLimiter(3);
    for (int i = 0; i < 3; i++) limiter.check("user-1");
    assertThatThrownBy(() -> limiter.check("user-1"))
        .isInstanceOf(ApiException.class)
        .hasMessageContaining("quá 3 câu hỏi");
  }

  @Test
  void countsEachUserSeparately() {
    var limiter = new ChatRateLimiter(1);
    limiter.check("user-1");
    assertThatCode(() -> limiter.check("user-2")).doesNotThrowAnyException();
  }

  @Test
  void zeroLimitDisablesThrottling() {
    var limiter = new ChatRateLimiter(0);
    for (int i = 0; i < 50; i++) limiter.check("user-1");
  }

  // --- Ward lookup used by the weather tools ---

  private Ward ward(String id, String name, String provinceId) {
    Ward ward = new Ward();
    ward.setId(id);
    ward.setName(name);
    ward.setProvinceId(provinceId);
    ward.setLatitude(new BigDecimal("21.00000"));
    ward.setLongitude(new BigDecimal("105.00000"));
    return ward;
  }

  private ChatWeatherService weatherLookup() {
    Province hanoi = new Province();
    hanoi.setId("01");
    hanoi.setName("Hà Nội");
    Province hanoiNeighbor = new Province();
    hanoiNeighbor.setId("33");
    hanoiNeighbor.setName("Hưng Yên");
    var geography = mock(GeographyService.class);
    Ward lang = ward("00004", "Phường Láng", "01");
    Ward ngocHa = ward("00007", "Phường Ngọc Hà", "01");
    Ward sameName = ward("12001", "Ngọc Hà", "33");
    var loaded = java.time.Instant.now();
    when(geography.provinces())
        .thenReturn(new GeographyService.Catalog<>(List.of(hanoi, hanoiNeighbor), loaded, false));
    when(geography.wards(null))
        .thenReturn(new GeographyService.Catalog<>(List.of(lang, ngocHa, sameName), loaded, false));
    when(geography.wards("01"))
        .thenReturn(new GeographyService.Catalog<>(List.of(lang, ngocHa), loaded, false));
    return new ChatWeatherService(geography, mock(OpenMeteoClient.class), json);
  }

  @Test
  void matchesWardIgnoringDiacriticsAndOverridesSelectedWard() {
    assertThat(weatherLookup().findWardId("Hom nay o Lang co mua khong?", "00007"))
        .isEqualTo("00004");
  }

  @Test
  void filtersSameWardNamesByProvinceInQuestion() {
    assertThat(weatherLookup().findWardId("Thời tiết Ngọc Hà, Hà Nội", "12001"))
        .isEqualTo("00007");
  }

  @Test
  void usesSelectedProvinceToResolveSameWardNames() {
    assertThat(weatherLookup().findWardId("Mưa ở Ngọc Hà không?", "00004"))
        .isEqualTo("00007");
  }

  @Test
  void asksForClarificationWhenWardNameIsAmbiguous() {
    assertThatThrownBy(() -> weatherLookup().findWardId("Mưa ở Ngọc Hà không?", null))
        .isInstanceOf(ApiException.class).hasMessageContaining("trùng khớp");
  }

  @Test
  void usesSelectedWardWhenQuestionHasNoPlaceName() {
    assertThat(weatherLookup().findWardId("Mai có mưa không?", "00007")).isEqualTo("00007");
  }

  @Test
  void keepsSelectedWardInNamedProvince() {
    assertThat(weatherLookup().findWardId("Thời tiết Hà Nội thế nào?", "00007")).isEqualTo("00007");
  }

  // --- Weather advisory ---

  @Test
  void advisoryStaysSilentWhenTheAssistantIsNotConfigured() {
    var gemini = mock(GeminiClient.class);
    when(gemini.configured()).thenReturn(false);
    var geography = mock(GeographyService.class);
    when(geography.ward("00004")).thenReturn(ward("00004", "Phường Láng", "01"));

    var advice = new AdviceService(mock(GeminiToolService.class), json, gemini, geography);
    var response = advice.advice("00004");

    assertThat(response.available()).isFalse();
    assertThat(response.reason()).contains("GEMINI_API_KEY");
    assertThat(response.advice()).isNull();
  }

  @Test
  void advisoryDegradesInsteadOfPropagatingUpstreamFailure() {
    var gemini = mock(GeminiClient.class);
    when(gemini.configured()).thenReturn(true);
    var geography = mock(GeographyService.class);
    when(geography.ward("00004")).thenReturn(ward("00004", "Phường Láng", "01"));
    var chat = mock(GeminiToolService.class);
    when(chat.answerForWard(anyString(), anyString(), any(), anyString()))
        .thenThrow(new ApiException(503, "Gemini đang quá tải, vui lòng thử lại sau ít phút."));

    var response = new AdviceService(chat, json, gemini, geography).advice("00004");

    assertThat(response.available()).isFalse();
    assertThat(response.reason()).contains("quá tải");
  }

  @Test
  void advisoryReusesOneGenerationPerWard() {
    var gemini = mock(GeminiClient.class);
    when(gemini.configured()).thenReturn(true);
    var geography = mock(GeographyService.class);
    when(geography.ward("00004")).thenReturn(ward("00004", "Phường Láng", "01"));
    var chat = mock(GeminiToolService.class);
    when(chat.answerForWard(anyString(), anyString(), any(), anyString()))
        .thenReturn("Trời lạnh, nhớ mặc áo ấm.");

    var advice = new AdviceService(chat, json, gemini, geography);
    var first = advice.advice("00004");
    var second = advice.advice("00004");

    assertThat(first.available()).isTrue();
    assertThat(second.advice()).isEqualTo(first.advice());
    // Cached: the second reader must not cost another Gemini call.
    verify(chat, times(1)).answerForWard(anyString(), eq("00004"), any(), anyString());
  }

}
