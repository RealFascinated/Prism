package cc.fascinated.prism.common.config;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.core.converter.AnnotatedType;
import io.swagger.v3.core.converter.ModelConverter;
import io.swagger.v3.core.converter.ModelConverterContext;
import io.swagger.v3.oas.annotations.media.Schema;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.util.Iterator;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.JavaType;

/**
 * Makes every DTO property required in the OpenAPI spec unless the field is marked {@link OptionalProperty} or its
 * {@code @Schema} says {@code NOT_REQUIRED}. Springdoc otherwise only marks properties required when they carry an
 * explicit {@code requiredMode}, which left most response fields optional and forced clients to invent defaults.
 * Property names are the JSON names the fields serialize under: the {@code @JsonProperty} value or the field name.
 */
@Configuration(proxyBeanMethods = false)
public class RequiredPropertyConverter {

	/**
	 * Registers the converter with springdoc, which applies every {@link ModelConverter} bean to each resolved model.
	 *
	 * @return the converter that adds required entries to resolved DTO schemas
	 */
	@Bean
	ModelConverter requiredProperties() {
		return new ModelConverter() {

			@Override
			public io.swagger.v3.oas.models.media.Schema<?> resolve(AnnotatedType annotatedType, ModelConverterContext context,
				Iterator<ModelConverter> chain) {
				io.swagger.v3.oas.models.media.Schema<?> resolved = chain.hasNext()
					? chain.next().resolve(annotatedType, context, chain)
					: null;
				Class<?> dtoClass = rawClass(annotatedType.getType());
				if (resolved == null || dtoClass == null) {
					return resolved;
				}
				io.swagger.v3.oas.models.media.Schema<?> model = definedModel(resolved, context);
				if (model == null || model.getProperties() == null) {
					return resolved;
				}
				for (Field field : dtoClass.getDeclaredFields()) {
					if (!isRequired(field)) {
						continue;
					}
					String propertyName = jsonName(field);
					if (model.getProperties().containsKey(propertyName)
						&& (model.getRequired() == null || !model.getRequired().contains(propertyName))) {
						model.addRequiredItem(propertyName);
					}
				}
				return resolved;
			}
		};
	}

	/**
	 * Finds the schema that holds a model's properties. Springdoc returns a reference for a named model and keeps the full
	 * schema in the context, so a reference is followed to that stored schema.
	 *
	 * @param resolved the schema the converter chain returned
	 * @param context the springdoc context holding every defined model
	 * @return the schema carrying the properties, or {@code null} when none is defined
	 */
	private static io.swagger.v3.oas.models.media.Schema<?> definedModel(io.swagger.v3.oas.models.media.Schema<?> resolved,
		ModelConverterContext context) {
		String reference = resolved.get$ref();
		if (reference == null) {
			return resolved;
		}
		return context.getDefinedModels().get(reference.substring(reference.lastIndexOf('/') + 1));
	}

	/**
	 * Decides whether a field of a resolved DTO must appear in the spec's {@code required} list.
	 *
	 * @param field the field of the DTO class (a record component's backing field for records)
	 * @return whether the field is a required instance field
	 */
	private static boolean isRequired(Field field) {
		if (Modifier.isStatic(field.getModifiers()) || field.isAnnotationPresent(OptionalProperty.class)) {
			return false;
		}
		Schema schema = field.getAnnotation(Schema.class);
		return schema == null || schema.requiredMode() != Schema.RequiredMode.NOT_REQUIRED;
	}

	/**
	 * Returns the JSON property name of a field: its {@code @JsonProperty} value, or the field name when that is empty.
	 *
	 * @param field the DTO field
	 * @return the name the field serializes under
	 */
	private static String jsonName(Field field) {
		JsonProperty jsonProperty = field.getAnnotation(JsonProperty.class);
		return jsonProperty == null || jsonProperty.value().isEmpty() ? field.getName() : jsonProperty.value();
	}

	/**
	 * Returns the class behind a resolved type. Springdoc passes Jackson {@link JavaType}s, which carry the class of a DTO
	 * even when it is wrapped in a generic collection.
	 *
	 * @param type the type springdoc is resolving
	 * @return the raw class, or {@code null} when the type has none
	 */
	private static Class<?> rawClass(Type type) {
		if (type instanceof Class<?> dtoClass) {
			return dtoClass;
		}
		if (type instanceof JavaType javaType) {
			return javaType.getRawClass();
		}
		if (type instanceof ParameterizedType parameterized && parameterized.getRawType() instanceof Class<?> raw) {
			return raw;
		}
		return null;
	}
}
