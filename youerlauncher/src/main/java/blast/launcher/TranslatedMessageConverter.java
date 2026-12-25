package blast.launcher;

import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.config.plugins.Plugin;
import org.apache.logging.log4j.core.pattern.ConverterKeys;
import org.apache.logging.log4j.core.pattern.LogEventPatternConverter;
import org.apache.logging.log4j.core.pattern.PatternConverter;

/** {@code %translatedMsg} in log4j2_youer.xml: the message, translated by {@link LogTranslator}. */
@Plugin(name = "BlastTranslatedMessage", category = PatternConverter.CATEGORY)
@ConverterKeys("translatedMsg")
public final class TranslatedMessageConverter extends LogEventPatternConverter {

    private TranslatedMessageConverter() {
        super("BlastTranslatedMessage", "message");
    }

    public static TranslatedMessageConverter newInstance(final String[] options) {
        return new TranslatedMessageConverter();
    }

    @Override
    public void format(final LogEvent event, final StringBuilder output) {
        final String message = event.getMessage().getFormattedMessage();
        try {
            output.append(LogTranslator.translateMessage(message));
        } catch (final RuntimeException ex) {
            output.append(message); // a translation must never hide a message
        }
    }
}
