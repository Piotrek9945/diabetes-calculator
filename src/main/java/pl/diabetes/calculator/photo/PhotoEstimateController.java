package pl.diabetes.calculator.photo;

import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;

/**
 * Estimates a meal from a photo with several AI models. Nothing is saved: the client adds the confirmed meal with
 * {@code POST /meal/custom}. {@code refCarbs} and {@code refKcal} (optional, the user's own values) are only saved
 * for the benchmark data set and never reach the models.
 */
@RestController
@RequestMapping("/meal/photo")
@RequiredArgsConstructor
public class PhotoEstimateController {

    private final PhotoEstimationService photoEstimationService;

    @PostMapping(value = "/estimate", consumes = MediaType.MULTIPART_FORM_DATA_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<PhotoEstimateResponse> estimate(@RequestParam("photo") MultipartFile photo,
                                                          @RequestParam(value = "sidePhoto", required = false)
                                                          MultipartFile sidePhoto,
                                                          @RequestParam(value = "labelPhoto", required = false)
                                                          MultipartFile labelPhoto,
                                                          @RequestParam(value = "note", required = false) String note,
                                                          @RequestParam(value = "requestId", required = false)
                                                          String requestId,
                                                          @RequestParam(value = "questionsAllowed", defaultValue = "true")
                                                          boolean questionsAllowed,
                                                          @RequestParam(value = "refCarbs", required = false)
                                                          Integer refCarbs,
                                                          @RequestParam(value = "refKcal", required = false)
                                                          Integer refKcal)
            throws IOException {
        return ResponseEntity.ok(photoEstimationService.estimate(photo.getBytes(),
                                                                 sidePhoto == null ? null : sidePhoto.getBytes(),
                                                                 labelPhoto == null ? null : labelPhoto.getBytes(),
                                                                 note, requestId, questionsAllowed,
                                                                 refCarbs, refKcal));
    }

    /**
     * Which models of the estimate started with {@code requestId} have answered. 404 when the id is unknown (not
     * started yet, invalid, or older than 10 minutes).
     */
    @GetMapping(value = "/estimate/progress", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<EstimateProgress> progress(@RequestParam("requestId") String requestId) {
        return photoEstimationService.progress(requestId)
                                     .map(ResponseEntity::ok)
                                     .orElseGet(() -> ResponseEntity.notFound().build());
    }
}
