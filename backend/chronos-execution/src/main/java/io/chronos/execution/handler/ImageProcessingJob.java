package io.chronos.execution.handler;

import com.fasterxml.jackson.databind.JsonNode;
import io.chronos.domain.spi.JobContext;
import io.chronos.domain.spi.JobHandler;
import io.chronos.domain.spi.JobResult;

import java.util.Map;

/**
 * CPU- and memory-intensive synthetic image convolution filter simulation without external imaging deps.
 */
public final class ImageProcessingJob implements JobHandler {
    public static final String TYPE = "IMAGE_PROCESSING";

    @Override
    public String jobType() {
        return TYPE;
    }

    @Override
    public JobResult execute(JobContext context) {
        JsonNode payload = PayloadHelper.parseObject(context.payloadJson());
        int width = (int) PayloadHelper.boundedLong(payload, "width", 128L, 16L, 1024L);
        int height = (int) PayloadHelper.boundedLong(payload, "height", 128L, 16L, 1024L);
        String filter = payload.path("filter").asText("BOX_BLUR");

        int[] input = new int[width * height];
        for (int i = 0; i < input.length; i++) {
            input[i] = (i * 31) & 0xFF;
        }

        long luminanceSum = 0L;
        for (int y = 1; y < height - 1; y++) {
            if ((y & 15) == 0) {
                context.throwIfCancelled();
            }
            for (int x = 1; x < width - 1; x++) {
                int idx = y * width + x;
                int blurred = (input[idx] + input[idx - 1] + input[idx + 1]
                        + input[idx - width] + input[idx + width]) / 5;
                luminanceSum += blurred;
            }
        }

        return JobResult.success(PayloadHelper.toJson(Map.of(
                "width", width,
                "height", height,
                "filter", filter,
                "pixelsProcessed", (width - 2) * (height - 2),
                "luminanceChecksum", luminanceSum
        )));
    }
}
