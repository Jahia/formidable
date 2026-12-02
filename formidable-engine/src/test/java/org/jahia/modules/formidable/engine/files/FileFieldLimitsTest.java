package org.jahia.modules.formidable.engine.files;

import org.jahia.services.content.JCRNodeWrapper;
import org.jahia.services.content.JCRPropertyWrapper;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;

import javax.jcr.nodetype.ItemDefinition;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.DynamicTest.dynamicTest;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The one function that gives a file field its effective limits: the lower of the field's value and the server's. */
class FileFieldLimitsTest {

    private static final long SERVER_BYTES = 10 * FileFieldLimits.BYTES_PER_MB;
    private static final int SERVER_FILES = 10;

    private record SizeCase(String what, Double fieldMb, long expected) {
    }

    @TestFactory
    Stream<DynamicTest> theEffectiveSizeIsTheLowerOfTheFieldAndTheServer() {
        return Stream.of(
                new SizeCase("an empty value takes the server limit", null, SERVER_BYTES),
                new SizeCase("a lower value wins", 2.5, 2_621_440),
                new SizeCase("a value equal to the server limit", 10.0, SERVER_BYTES),
                // an old value, saved before an administrator lowered the server limit: the lower one wins
                new SizeCase("a value above the server limit is lowered", 50.0, SERVER_BYTES),
                new SizeCase("zero reads as empty", 0.0, SERVER_BYTES),
                new SizeCase("a negative value reads as empty", -1.0, SERVER_BYTES),
                new SizeCase("not a number reads as empty", Double.NaN, SERVER_BYTES),
                new SizeCase("a value under one byte reads as empty", 0.0000001, SERVER_BYTES),
                new SizeCase("decimals are rounded down to a whole byte", 0.0005, 524)
        ).map(each -> dynamicTest(each.what(), () -> assertEquals(each.expected(),
                new FileFieldLimits(each.fieldMb(), null, true).maxFileSizeBytes(SERVER_BYTES))));
    }

    private record CountCase(String what, Long fieldFiles, boolean multiple, int expected) {
    }

    @TestFactory
    Stream<DynamicTest> theEffectiveCountIsTheLowerOfTheFieldAndTheServer() {
        return Stream.of(
                new CountCase("an empty value takes the server limit", null, true, SERVER_FILES),
                new CountCase("a lower value wins", 3L, true, 3),
                new CountCase("one file, the lowest value", 1L, true, 1),
                new CountCase("a value above the server limit is lowered", 50L, true, SERVER_FILES),
                new CountCase("zero reads as empty", 0L, true, SERVER_FILES),
                new CountCase("a negative value reads as empty", -2L, true, SERVER_FILES),
                new CountCase("a field that takes one file takes one, whatever its value", 5L, false, 1),
                new CountCase("a field that takes one file and has no value takes one", null, false, 1)
        ).map(each -> dynamicTest(each.what(), () -> assertEquals(each.expected(),
                new FileFieldLimits(null, each.fieldFiles(), each.multiple()).maxFiles(SERVER_FILES))));
    }

    @Test
    void aFieldWithNoLimitOfItsOwnTakesTheServerLimits() {
        assertEquals(SERVER_BYTES, FileFieldLimits.NONE.maxFileSizeBytes(SERVER_BYTES));
        assertEquals(SERVER_FILES, FileFieldLimits.NONE.maxFiles(SERVER_FILES));
    }

    /** A field node that takes several files, with its own size and count. */
    static JCRNodeWrapper fieldNode(double sizeMb, long files) throws Exception {
        return fieldNode(sizeMb, files, true);
    }

    private static JCRNodeWrapper fieldNode(double sizeMb, long files, boolean takesSeveral) throws Exception {
        JCRNodeWrapper field = mock(JCRNodeWrapper.class);
        JCRPropertyWrapper size = mock(JCRPropertyWrapper.class);
        JCRPropertyWrapper count = mock(JCRPropertyWrapper.class);
        JCRPropertyWrapper multiple = mock(JCRPropertyWrapper.class);
        when(size.getDouble()).thenReturn(sizeMb);
        when(count.getLong()).thenReturn(files);
        when(multiple.getBoolean()).thenReturn(takesSeveral);
        when(field.hasProperty(FileFieldLimits.MAX_FILE_SIZE_MB)).thenReturn(true);
        when(field.hasProperty(FileFieldLimits.MAX_FILES)).thenReturn(true);
        when(field.hasProperty(FileFieldLimits.MULTIPLE_FILES)).thenReturn(true);
        when(field.getProperty(FileFieldLimits.MAX_FILE_SIZE_MB)).thenReturn(size);
        when(field.getProperty(FileFieldLimits.MAX_FILES)).thenReturn(count);
        when(field.getProperty(FileFieldLimits.MULTIPLE_FILES)).thenReturn(multiple);
        return field;
    }

    @Test
    void theLimitsAreReadFromTheFieldNode() throws Exception {
        assertEquals(new FileFieldLimits(1.5, 4L, true), FileFieldLimits.of(fieldNode(1.5, 4L)));
        assertEquals(new FileFieldLimits(1.5, 4L, false), FileFieldLimits.of(fieldNode(1.5, 4L, false)));
    }

    @Test
    void aFieldWithoutTheMultipleValueReadsTheDefinitionJahiaAnswers() throws Exception {
        // Verifies the definition Jahia answers for "multiple": fmdb:inputFile's own declares the setting, off by
        // default; a residual definition (- * (string)) of a third-party type, answered for any name, and no
        // definition do not, so such a field takes several files.
        JCRNodeWrapper field = mock(JCRNodeWrapper.class);

        assertEquals(new FileFieldLimits(null, null, false),
                FileFieldLimits.of(field, answering(FileFieldLimits.MULTIPLE_FILES)));
        assertEquals(new FileFieldLimits(null, null, true), FileFieldLimits.of(field, answering("*")));
        assertEquals(new FileFieldLimits(null, null, true), FileFieldLimits.of(field, name -> null));
        assertEquals(new FileFieldLimits(null, null, true), FileFieldLimits.of(field));
        verify(field).getApplicablePropertyDefinition(FileFieldLimits.MULTIPLE_FILES);
    }

    private static FileFieldLimits.DefinitionLookup answering(String definitionName) {
        ItemDefinition definition = mock(ItemDefinition.class);
        when(definition.getName()).thenReturn(definitionName);
        return name -> FileFieldLimits.MULTIPLE_FILES.equals(name) ? definition : null;
    }
}
