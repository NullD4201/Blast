package blast.mixin.api;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks a Mixin, or a method that it adds to Minecraft, as safe to run in several regions at the same time, so that Blast
 * does not serialize it. Other servers ignore it. Rules for the Mixin come first.
 */
@Retention(RetentionPolicy.CLASS)
@Target({ElementType.TYPE, ElementType.METHOD})
public @interface BlastParallel {
}
