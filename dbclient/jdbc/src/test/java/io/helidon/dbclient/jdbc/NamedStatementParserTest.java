/*
 * Copyright (c) 2025 Oracle and/or its affiliates.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package io.helidon.dbclient.jdbc;

import java.util.List;

import org.junit.jupiter.api.Test;

import static org.hamcrest.CoreMatchers.is;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.empty;

/**
 * Tests for {@link NamedStatementParser} documenting current behavior.
 * These tests capture the existing implementation behavior to prevent
 * unintended changes when refactoring.
 */
class NamedStatementParserTest {

    @Test
    void testBasicParameterParsing() {
        NamedStatementParser parser = new NamedStatementParser("SELECT * FROM table WHERE id = :id");

        String convertedSql = parser.convert();
        List<String> parameters = parser.namesOrder();

        assertThat(convertedSql, is("SELECT * FROM table WHERE id = ?"));
        assertThat(parameters, contains("id"));
    }

    @Test
    void testMultipleParameters() {
        NamedStatementParser parser = new NamedStatementParser("SELECT * FROM table WHERE name = :name AND age = :age");

        String convertedSql = parser.convert();
        List<String> parameters = parser.namesOrder();

        assertThat(convertedSql, is("SELECT * FROM table WHERE name = ? AND age = ?"));
        assertThat(parameters, contains("name", "age"));
    }

    @Test
    void testDuplicateParameters() {
        NamedStatementParser parser = new NamedStatementParser("SELECT * FROM table WHERE name = :name OR nickname = :name");

        String convertedSql = parser.convert();
        List<String> parameters = parser.namesOrder();

        assertThat(convertedSql, is("SELECT * FROM table WHERE name = ? OR nickname = ?"));
        assertThat(parameters, contains("name", "name"));
    }

    @Test
    void testParametersInsideStrings_AreIgnored() {
        // This documents current behavior: parameters inside single quotes are NOT parsed
        NamedStatementParser parser = new NamedStatementParser("SELECT 'column with :ignored param' FROM table WHERE id = :real");

        String convertedSql = parser.convert();
        List<String> parameters = parser.namesOrder();

        assertThat(convertedSql, is("SELECT 'column with :ignored param' FROM table WHERE id = ?"));
        assertThat(parameters, contains("real"));
    }

    @Test
    void testMixedStringAndParameter() {
        // Your specific example case
        NamedStatementParser parser = new NamedStatementParser("SELECT ':ignored', * FROM table WHERE name = :real");

        String convertedSql = parser.convert();
        List<String> parameters = parser.namesOrder();

        assertThat(convertedSql, is("SELECT ':ignored', * FROM table WHERE name = ?"));
        assertThat(parameters, contains("real"));
    }

    @Test
    void testParametersInSingleLineComments_AreIgnored() {
        NamedStatementParser parser = new NamedStatementParser("SELECT * FROM table -- WHERE id = :ignored\nWHERE name = :real");

        String convertedSql = parser.convert();
        List<String> parameters = parser.namesOrder();

        assertThat(convertedSql, is("SELECT * FROM table -- WHERE id = :ignored\nWHERE name = ?"));
        assertThat(parameters, contains("real"));
    }

    @Test
    void testParametersInMultiLineComments_AreIgnored() {
        NamedStatementParser parser = new NamedStatementParser("SELECT * FROM table /* WHERE id = :ignored */ WHERE name = :real");

        String convertedSql = parser.convert();
        List<String> parameters = parser.namesOrder();

        assertThat(convertedSql, is("SELECT * FROM table /* WHERE id = :ignored */ WHERE name = ?"));
        assertThat(parameters, contains("real"));
    }

    @Test
    void testInvalidParameterNames() {
        // Colon followed by non-identifier characters should not be treated as parameters
        NamedStatementParser parser = new NamedStatementParser("SELECT * FROM table WHERE id = :123invalid AND name = :valid");

        String convertedSql = parser.convert();
        List<String> parameters = parser.namesOrder();

        assertThat(convertedSql, is("SELECT * FROM table WHERE id = :123invalid AND name = ?"));
        assertThat(parameters, contains("valid"));
    }

    @Test
    void testColonOnly() {
        NamedStatementParser parser = new NamedStatementParser("SELECT * FROM table WHERE column : value");

        String convertedSql = parser.convert();
        List<String> parameters = parser.namesOrder();

        assertThat(convertedSql, is("SELECT * FROM table WHERE column : value"));
        assertThat(parameters, empty());
    }

    @Test
    void testDoubleColon() {
        // Double colon is now treated as PostgreSQL cast syntax, not as parameter
        // The old behavior (:param -> :?) was an edge case that's unlikely to be used
        NamedStatementParser parser = new NamedStatementParser("SELECT * FROM table WHERE id = ::param");

        String convertedSql = parser.convert();
        List<String> parameters = parser.namesOrder();

        // :: is preserved (treated as cast syntax), no parameters extracted
        assertThat(convertedSql, is("SELECT * FROM table WHERE id = ::param"));
        assertThat(parameters, empty());
    }

    @Test
    void testParameterWithUnderscore() {
        NamedStatementParser parser = new NamedStatementParser("SELECT * FROM table WHERE id = :_private AND user_id = :user_name");

        String convertedSql = parser.convert();
        List<String> parameters = parser.namesOrder();

        assertThat(convertedSql, is("SELECT * FROM table WHERE id = ? AND user_id = ?"));
        assertThat(parameters, contains("_private", "user_name"));
    }

    @Test
    void testParameterWithNumbers() {
        NamedStatementParser parser = new NamedStatementParser("SELECT * FROM table WHERE id = :param1 AND value = :value2");

        String convertedSql = parser.convert();
        List<String> parameters = parser.namesOrder();

        assertThat(convertedSql, is("SELECT * FROM table WHERE id = ? AND value = ?"));
        assertThat(parameters, contains("param1", "value2"));
    }

    @Test
    void testParameterAtEndOfStatement() {
        NamedStatementParser parser = new NamedStatementParser("SELECT * FROM table WHERE id = :param");

        String convertedSql = parser.convert();
        List<String> parameters = parser.namesOrder();

        assertThat(convertedSql, is("SELECT * FROM table WHERE id = ?"));
        assertThat(parameters, contains("param"));
    }

    @Test
    void testEmptyStatement() {
        NamedStatementParser parser = new NamedStatementParser("");

        String convertedSql = parser.convert();
        List<String> parameters = parser.namesOrder();

        assertThat(convertedSql, is(""));
        assertThat(parameters, empty());
    }

    @Test
    void testStatementWithoutParameters() {
        NamedStatementParser parser = new NamedStatementParser("SELECT * FROM table WHERE id = 123");

        String convertedSql = parser.convert();
        List<String> parameters = parser.namesOrder();

        assertThat(convertedSql, is("SELECT * FROM table WHERE id = 123"));
        assertThat(parameters, empty());
    }

    @Test
    void testNestedComments() {
        // Multi-line comments don't nest, so /* inside comment is just text
        NamedStatementParser parser = new NamedStatementParser("SELECT * /* outer /* inner :ignored */ still in comment */ FROM table WHERE id = :param");

        String convertedSql = parser.convert();
        List<String> parameters = parser.namesOrder();

        assertThat(convertedSql, is("SELECT * /* outer /* inner :ignored */ still in comment */ FROM table WHERE id = ?"));
        assertThat(parameters, contains("param"));
    }

    @Test
    void testIncompleteCommentSequences() {
        // Single slash or dash should not trigger comment mode
        NamedStatementParser parser = new NamedStatementParser("SELECT * FROM table WHERE path = '/some/path' AND value = :param");

        String convertedSql = parser.convert();
        List<String> parameters = parser.namesOrder();

        assertThat(convertedSql, is("SELECT * FROM table WHERE path = '/some/path' AND value = ?"));
        assertThat(parameters, contains("param"));
    }

    @Test
    void testCarriageReturnLineFeedHandling() {
        // Test CR LF sequence in single line comments
        NamedStatementParser parser = new NamedStatementParser("SELECT * FROM table -- comment with :ignored\r\nWHERE id = :param");

        String convertedSql = parser.convert();
        List<String> parameters = parser.namesOrder();

        assertThat(convertedSql, is("SELECT * FROM table -- comment with :ignored\r\nWHERE id = ?"));
        assertThat(parameters, contains("param"));
    }

    @Test
    void testParameterFollowedBySpecialCharacters() {
        // Parameters can be followed by various punctuation
        NamedStatementParser parser = new NamedStatementParser("SELECT * FROM table WHERE (id = :param1) AND name IN (:param2, :param3);");

        String convertedSql = parser.convert();
        List<String> parameters = parser.namesOrder();

        assertThat(convertedSql, is("SELECT * FROM table WHERE (id = ?) AND name IN (?, ?);"));
        assertThat(parameters, contains("param1", "param2", "param3"));
    }

    @Test
    void testStringWithEscapedQuotes() {
        // Note: This tests current behavior. SQL strings with escaped quotes
        // might not be handled as expected depending on SQL dialect
        NamedStatementParser parser = new NamedStatementParser("SELECT * FROM table WHERE name = 'can''t find :ignored' AND id = :real");

        String convertedSql = parser.convert();
        List<String> parameters = parser.namesOrder();

        assertThat(convertedSql, is("SELECT * FROM table WHERE name = 'can''t find :ignored' AND id = ?"));
        assertThat(parameters, contains("real"));
    }

    @Test
    void testComplexMixedScenario() {
        // Complex example combining strings, comments, and parameters
        String sql = "SELECT 'User: :fake', /* comment with :ignored */ id FROM users " +
                    "-- WHERE deleted = :also_ignored\n" +
                    "WHERE active = :active AND name = :username";
        NamedStatementParser parser = new NamedStatementParser(sql);

        String convertedSql = parser.convert();
        List<String> parameters = parser.namesOrder();

        String expectedSql = "SELECT 'User: :fake', /* comment with :ignored */ id FROM users " +
                           "-- WHERE deleted = :also_ignored\n" +
                           "WHERE active = ? AND name = ?";

        assertThat(convertedSql, is(expectedSql));
        assertThat(parameters, contains("active", "username"));
    }

    @Test
    void testLongParameterName() {
        // Test with very long parameter name
        String longParamName = "very_long_parameter_name_with_many_characters_and_underscores_123";
        NamedStatementParser parser = new NamedStatementParser("SELECT * FROM table WHERE id = :" + longParamName);

        String convertedSql = parser.convert();
        List<String> parameters = parser.namesOrder();

        assertThat(convertedSql, is("SELECT * FROM table WHERE id = ?"));
        assertThat(parameters, contains(longParamName));
    }

    @Test
    void testPostgreSQLDoubleColonCastSyntax() {
        // PostgreSQL uses :: for type casting, e.g., '123'::integer
        // The parser should handle this correctly and NOT treat ::integer as a parameter
        NamedStatementParser parser = new NamedStatementParser("SELECT '123'::integer, name FROM users WHERE id = :userId");

        String convertedSql = parser.convert();
        List<String> parameters = parser.namesOrder();

        // Should preserve PostgreSQL cast syntax and only find the real parameter
        assertThat(convertedSql, is("SELECT '123'::integer, name FROM users WHERE id = ?"));
        assertThat(parameters, contains("userId"));
    }
}