package forge.util;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.HashMap;
import java.util.Map;

import com.thoughtworks.xstream.converters.ConversionException;
import com.thoughtworks.xstream.converters.Converter;
import com.thoughtworks.xstream.converters.MarshallingContext;
import com.thoughtworks.xstream.converters.UnmarshallingContext;
import com.thoughtworks.xstream.io.HierarchicalStreamReader;
import com.thoughtworks.xstream.io.HierarchicalStreamWriter;

/**
 * Saves an enum as its name, on every platform. XStream does not do that on iOS, because it takes the Java there for one
 * without enums. It wrote all fields of the enum instead, and could not read them again if one is a lambda, as in
 * DeckSection. This reads those older saves too.
 */
public final class EnumSaveConverter implements Converter {
    @SuppressWarnings("rawtypes")
    @Override
    public boolean canConvert(final Class type) {
        return type != null && Enum.class.isAssignableFrom(type);
    }

    @Override
    public void marshal(final Object source, final HierarchicalStreamWriter writer, final MarshallingContext context) {
        writer.setValue(((Enum<?>) source).name());
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    @Override
    public Object unmarshal(final HierarchicalStreamReader reader, final UnmarshallingContext context) {
        Class type = context.getRequiredType();
        if (!type.isEnum() && type.getSuperclass() != null && type.getSuperclass().isEnum()) {
            type = type.getSuperclass(); //a constant with a body
        }
        if (!reader.hasMoreChildren()) {
            return Enum.valueOf(type, reader.getValue().trim());
        }
        //the older form: <name>Main</name><ordinal>0</ordinal> and the fields of the enum itself
        final Map<String, String> values = new HashMap<>();
        collect(reader, values, 0);
        for (final Object constant : type.getEnumConstants()) {
            if (((Enum<?>) constant).name().equals(values.get("name"))) {
                return constant;
            }
        }
        //without the name: the constant with the same texts, such as nameLbl
        for (final Object constant : type.getEnumConstants()) {
            if (hasTexts(constant, type, values)) {
                return constant;
            }
        }
        throw new ConversionException("No constant of " + type.getName());
    }

    private static void collect(final HierarchicalStreamReader reader, final Map<String, String> values, final int depth) {
        while (reader.hasMoreChildren()) {
            reader.moveDown();
            if (reader.hasMoreChildren()) {
                if (depth < 4) {
                    collect(reader, values, depth + 1);
                }
            } else if (!values.containsKey(reader.getNodeName())) {
                values.put(reader.getNodeName(), reader.getValue().trim());
            }
            reader.moveUp();
        }
    }

    private static boolean hasTexts(final Object constant, final Class<?> type, final Map<String, String> values) {
        boolean found = false;
        for (final Field field : type.getDeclaredFields()) {
            if (field.getType() == String.class && !Modifier.isStatic(field.getModifiers()) && values.containsKey(field.getName())) {
                try {
                    field.setAccessible(true);
                    if (!values.get(field.getName()).equals(field.get(constant))) {
                        return false;
                    }
                    found = true;
                } catch (IllegalAccessException e) {
                    return false;
                }
            }
        }
        return found;
    }
}
