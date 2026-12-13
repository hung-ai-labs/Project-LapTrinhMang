package vn.edu.ptit.weather.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.text.Normalizer;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import vn.edu.ptit.weather.entity.Province;
import vn.edu.ptit.weather.entity.Ward;
import vn.edu.ptit.weather.exception.ApiException;

@Service
@RequiredArgsConstructor
class ChatWeatherService {
  private final GeographyService geography;
  private final OpenMeteoClient openMeteo;
  private final ObjectMapper json;

  String findWardId(String question, String selectedWardId) {
    String text = " " + normalize(question) + " ";
    Province province = geography.provinces().rows().stream()
        .filter(candidate -> mentions(text, candidate.getName()))
        .max(Comparator.comparingInt(candidate -> placeName(candidate.getName()).length()))
        .orElse(null);

    List<Ward> wards = geography.wards(province == null ? null : province.getId()).rows();
    List<Ward> matches = wards.stream()
        .filter(ward -> mentions(text, ward.getName()))
        .sorted(Comparator.comparingInt((Ward ward) -> placeName(ward.getName()).length()).reversed())
        .toList();
    if (!matches.isEmpty()) {
      int longest = placeName(matches.get(0).getName()).length();
      List<Ward> best = matches.stream()
          .filter(ward -> placeName(ward.getName()).length() == longest)
          .toList();
      if (best.size() == 1) return best.get(0).getId();
      for (Ward ward : best) {
        if (Objects.equals(ward.getId(), selectedWardId)) return selectedWardId;
      }
      String selectedProvinceId = wards.stream()
          .filter(ward -> Objects.equals(ward.getId(), selectedWardId))
          .map(Ward::getProvinceId)
          .findFirst()
          .orElse(null);
      List<Ward> localMatches = best.stream()
          .filter(ward -> Objects.equals(ward.getProvinceId(), selectedProvinceId))
          .toList();
      if (localMatches.size() == 1) return localMatches.get(0).getId();
      throw new ApiException(422, "Có nhiều địa điểm trùng khớp. Hãy ghi rõ xã/phường và tỉnh/thành.");
    }

    if (province == null) return selectedWardId;
    return wards.stream()
        .filter(ward -> ward.getLatitude() != null && ward.getLongitude() != null)
        .min(Comparator.comparing(ward -> !Objects.equals(ward.getId(), selectedWardId)))
        .map(Ward::getId)
        .orElseThrow(() -> new ApiException(422, "Hãy chọn một xã/phường trong " + province.getName() + "."));
  }

  private static boolean mentions(String text, String name) {
    String normalized = placeName(name);
    return !normalized.isBlank() && text.contains(" " + normalized + " ");
  }

  private static String placeName(String name) {
    return normalize(name).replaceFirst("^(phuong|xa|thi tran|dac khu|tinh|thanh pho) ", "");
  }

  private static String normalize(String text) {
    return Normalizer.normalize(text.toLowerCase(Locale.ROOT), Normalizer.Form.NFD)
        .replaceAll("\\p{M}+", "")
        .replace('đ', 'd')
        .replaceAll("[^a-z0-9]+", " ")
        .strip();
  }

  ObjectNode load(String wardId) {
    ObjectNode context = json.createObjectNode();
    if (wardId == null || wardId.isBlank()) {
      return context.put("error", "Người dùng chưa chọn xã/phường.");
    }
    try {
      Ward ward = geography.coordinates(wardId);
      context.put("ward_name", ward.getName());
      context.put("province_name", geography.province(ward.getProvinceId()).getName());
      JsonNode data = openMeteo.fetch(
          ward.getLatitude().doubleValue(),
          ward.getLongitude().doubleValue(),
          Map.of(
              "current", "temperature_2m,apparent_temperature,relative_humidity_2m,wind_speed_10m,"
                  + "wind_gusts_10m,precipitation,uv_index",
              "daily", "temperature_2m_min,temperature_2m_max,precipitation_sum,precipitation_probability_max,wind_speed_10m_max",
              "forecast_days", "7",
              "timeformat", "iso8601"));
      if (!data.path("current").isObject() && !data.path("daily").isObject()) {
        return context.put("error", "Open-Meteo chưa có dữ liệu cho địa phương này.");
      }
      context.put("source", "Open-Meteo");
      context.put("timezone", data.path("timezone").asText("Asia/Ho_Chi_Minh"));
      context.set("current", data.path("current"));
      context.set("current_units", data.path("current_units"));
      context.set("daily_forecast", data.path("daily"));
      context.set("daily_units", data.path("daily_units"));
    } catch (ApiException e) {
      context.put("error", "Chưa lấy được dữ liệu thời tiết cho xã/phường đã chọn.");
    }
    return context;
  }
}
