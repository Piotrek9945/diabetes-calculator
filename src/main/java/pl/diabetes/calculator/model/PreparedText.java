package pl.diabetes.calculator.model;

import org.apache.commons.lang3.StringUtils;

import java.util.Objects;

public class PreparedText {
    private final String text;

    public PreparedText(String text) {
        this.text = StringUtils.normalizeSpace(text);
    }

    public String get() {
        return text;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        PreparedText that = (PreparedText) o;
        return text.equalsIgnoreCase(that.text);
    }

    @Override
    public int hashCode() {
        return Objects.hashCode(text.toLowerCase());
    }
}
