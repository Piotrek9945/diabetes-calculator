package pl.diabetes.calculator.client;

import lombok.Builder;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * A Todoist task created through Home Assistant's {@code todoist.new_task} action. Only {@code content} is required;
 * empty fields are left out, so Todoist uses its defaults.
 *
 * @param content            title
 * @param description        body (several lines allowed)
 * @param project            project name, e.g. "Zadania" (Todoist's Inbox when empty)
 * @param section            section of the project
 * @param labels             label names
 * @param priority           1 (normal) to 4 (urgent)
 * @param dueDateString      natural language due date, e.g. "in 7 days at 10:00"
 * @param dueDateLang        language of {@code dueDateString} (Todoist's default "en" when empty)
 * @param reminderDateString natural language reminder time (Todoist Pro)
 * @param reminderDateLang   language of {@code reminderDateString}
 */
@Builder
public record TodoistTask(String content,
                          String description,
                          String project,
                          String section,
                          List<String> labels,
                          Integer priority,
                          String dueDateString,
                          String dueDateLang,
                          String reminderDateString,
                          String reminderDateLang) {

    public TodoistTask {
        if (content == null || content.isBlank()) {
            throw new IllegalArgumentException("Zadanie Todoist bez tytułu");
        }
        if (priority != null && (priority < 1 || priority > 4)) {
            throw new IllegalArgumentException("Priorytet zadania Todoist musi być od 1 do 4: " + priority);
        }
    }

    /** The data of the Home Assistant action ({@code todoist.new_task} field names). */
    public Map<String, Object> serviceData() {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("content", content);
        putIfPresent(data, "description", description);
        putIfPresent(data, "project", project);
        putIfPresent(data, "section", section);
        if (labels != null && !labels.isEmpty()) {
            data.put("labels", labels);
        }
        if (priority != null) {
            data.put("priority", priority);
        }
        putIfPresent(data, "due_date_string", dueDateString);
        putIfPresent(data, "due_date_lang", dueDateLang);
        putIfPresent(data, "reminder_date_string", reminderDateString);
        putIfPresent(data, "reminder_date_lang", reminderDateLang);
        return data;
    }

    private static void putIfPresent(Map<String, Object> data, String key, String value) {
        if (value != null && !value.isBlank()) {
            data.put(key, value);
        }
    }
}
