package vn.edu.ptit.weather.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
class GeminiToolService {
  private final ChatWeatherService weather;
  private final GeminiClient gemini;
  private final ObjectMapper json;

  String answerQuestion(String question, String selectedWardId, ArrayNode history, String instructions) {
    String wardId = weather.findWardId(question, selectedWardId);
    return answerForWard(question, wardId, history, instructions);
  }

  String answerForWard(String question, String wardId, ArrayNode history, String instructions) {
    ObjectNode weatherData = weather.load(wardId);
    String prompt = "Dữ liệu thời tiết Open-Meteo:\n" + weatherData + "\n\nCâu hỏi:\n" + question;

    ObjectNode message = history.addObject();
    message.put("role", "user");
    message.putArray("parts").addObject().put("text", prompt);
    return gemini.generateAnswer(history, instructions);
  }
}
