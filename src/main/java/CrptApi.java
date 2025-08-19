import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.Base64;
import java.util.Deque;
import java.util.concurrent.TimeUnit;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;


public class CrptApi {

    private  final long intervalMiliseconds;
    private final int requestLimit;
    private final Object lock= new Object();
    private final Deque<Long> requestTimes = new ArrayDeque<>();
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;

    public CrptApi(TimeUnit timeUnit, int requestLimit) {

        this.intervalMiliseconds = timeUnit.toMillis(5);
        this.requestLimit = requestLimit;

        this.httpClient = HttpClient.newHttpClient();
        this.objectMapper = new ObjectMapper();
    }


    private void speedLimit() throws InterruptedException {

        synchronized (lock) {

            long currentTime = System.currentTimeMillis();

            /* очистка старых меток
             * пока очередь не пуста и разница между самой свежей
             * и самой старой меткой ≥ окно, то выбрасываем голову очереди */
            while (!requestTimes.isEmpty() && currentTime - requestTimes.peekFirst() >= intervalMiliseconds) {
                requestTimes.pollFirst();
            }
            //если много запросов, новый не пропускаем
            while (requestTimes.size() >= requestLimit) {

                long waitTime = intervalMiliseconds - (currentTime - requestTimes.peekFirst());

                //ждём не дольше waitTime миллисекунд,
                // при этом монитор lock освобождается,
                // и другие потоки могут зайти
                if (waitTime > 0) {
                    lock.wait(waitTime);
                }
                currentTime = System.currentTimeMillis();
            }

            requestTimes.addLast(currentTime);
        }
    }
    public String createDocument(Object document, String signature) throws InterruptedException, IOException {
        speedLimit();

        // Если нужна сериализация в JSON, то тогда воспользуемся библетекой Jackson

        String documentJson = objectMapper.writeValueAsString(document);
        String productDocumentBase64 = Base64.getEncoder().encodeToString(documentJson.getBytes(StandardCharsets.UTF_8));
        String signatureBase64 = Base64.getEncoder().encodeToString(signature.getBytes(StandardCharsets.UTF_8));

        //стр 44  и 108 (MANUAL формат json) и LP_INTRODUCE_GOODS(Ввод в оборот. Производство РФ. JSON (MANUAL))
        String jsonBody = "{" +
                " \"document_format \": \"MANUAL \"," +
                " \" product_document \": \"" + productDocumentBase64 + "\"," +
                " \"type \": \" LP_INTRODUCE_GOODS \"," +
                " \" signature \": \" " + signatureBase64 + "\" " +
                "}";

        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("https://ismp.crpt.ru/api/v3/lk/documents/create"))    //ссылка с 44 стр
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(jsonBody))
                .build();

        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() == 200 || response.statusCode() == 201) {
            return response.body();
        } else {
            throw new IOException("Ошибка со статусом " + response.statusCode());
        }
    }
}