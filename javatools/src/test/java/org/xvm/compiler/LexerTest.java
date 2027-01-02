package org.xvm.compiler;

import java.io.File;
import java.util.List;
import java.util.Map;
import java.util.StringJoiner;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import org.xvm.asm.ErrorList;
import org.xvm.testing.Await;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * TODO
 */
public class LexerTest {
    public static void main(String[] args)
            throws Exception {
        if (args.length < 1 || args[0].isEmpty()) {
            out("file name required");
            return;
        }

        File file = new File(args[0]);
        if (!(file.exists() && file.canRead())) {
            out("cannot read file: " + args[0]);
            return;
        }

        Source source = new Source(file);
        lexit(source);
    }

    @Test
    public void testNumbers() {
        assertTokens("0 1 -1 12345 +12345 .123 -.123 +.123 0.123 -0.123 +0.123",
                "LIT_INT=0 LIT_INT=1 SUB LIT_INT=1 LIT_INT=12345 ADD LIT_INT=12345 " +
                "LIT_DEC=0.123 SUB LIT_DEC=0.123 ADD LIT_DEC=0.123 " +
                "LIT_DEC=0.123 SUB LIT_DEC=0.123 ADD LIT_DEC=0.123");
    }

    @Test
    public void testPointWithoutFraction() {
        // a point that no digit follows is not part of a number
        assertTokens("+. -. 0. 123. ._5", "ADD DOT SUB DOT LIT_INT=0 DOT LIT_INT=123 DOT DOT IDENTIFIER=_5");
    }

    @Test
    public void testPointsOfRanges() {
        assertTokens("1..5 1...5", "LIT_INT=1 I_RANGE_I LIT_INT=5 LIT_INT=1 I_RANGE_I LIT_DEC=0.5");
    }

    @Test
    public void testTypedFractions() {
        assertTokens("Dec64:.5 Dec64:-.5 Dec64:-0.5", "LIT_DEC64=0.5 LIT_DEC64=-0.5 LIT_DEC64=-0.5");
    }

    @Test
    public void testFractionsLeadingZeros() {
        assertTokens("0.001 .00001230 0.00 -.00001230 -0.00",
                "LIT_DEC=0.001 LIT_DEC=0.00001230 LIT_DEC=0.00 SUB LIT_DEC=0.00001230 SUB LIT_DEC=0.00");
    }

    @Test
    public void testENumbers() {
        assertTokens("1e10 .123e43 -2.5E-99", "LIT_DEC=1E+10 LIT_DEC=1.23E+42 SUB LIT_DEC=2.5E-99");
    }

    @Test
    public void testBinaryExponentsAndFractions() {
        assertTokens("1p10 .123p43 -2.5P-99 0x123.ABC 0b001.1001 0o713.415",
                "LIT_FLOAT=1p10 LIT_FLOAT=.123p43 SUB LIT_FLOAT=2.5P-99 " +
                "LIT_FLOAT=0x123.ABC LIT_FLOAT=0b001.1001 LIT_FLOAT=0o713.415");
    }

    @Test
    public void testHexNums() {
        assertTokens("0x0 0X0 0x123 0x01 0xAb10 0Xf -0xf -0X00",
                "LIT_INT=0 LIT_INT=0 LIT_INT=291 LIT_INT=1 LIT_INT=43792 LIT_INT=15 SUB LIT_INT=15 SUB LIT_INT=0");
    }

    @Test
    public void testBinNums() {
        assertTokens("0b0 0B0 0b101 0b01 0b00_010 0B1 -0b1111 -0b1110_",
                "LIT_INT=0 LIT_INT=0 LIT_INT=5 LIT_INT=1 LIT_INT=2 LIT_INT=1 SUB LIT_INT=15 SUB LIT_INT=14");
    }

    @Test
    public void testOctNums() {
        assertTokens("0o0 0o123 0o01 0o7710 -0o771 -0o00",
                "LIT_INT=0 LIT_INT=83 LIT_INT=1 LIT_INT=4040 SUB LIT_INT=505 SUB LIT_INT=0");
    }

    @ParameterizedTest
    @ValueSource(strings = {"0x", "0X", "0b", "0B", "0o", "0b_1110", "0x.5", "0b.5"})
    public void testNumbersWithoutLeadingDigit(String source) {
        ErrorList errlist = new ErrorList(5);
        tokens(source, errlist);
        assertEquals(List.of(Lexer.ILLEGAL_NUMBER), errlist.getErrors().stream().map(ErrorList.ErrorInfo::getCode).toList());
    }

    @Test
    public void anUnterminatedStringAtTheEndOfTheSourceIsReportedOnceAndEndsTheTokens() {
        // the lexer used to report the same error for ever at the end of the source, and the
        // error list dropped each report after the first as a duplicate, so it never stopped
        for (String text : List.of("String s = \"abc", "String s = $\"abc", "String s = \\|abc")) {
            ErrorList errs  = new ErrorList(5);
            Lexer     lexer = new Lexer(new Source(text), errs);
            Await.run("lexing " + text, () -> {
                while (lexer.hasNext()) {
                    lexer.next();
                }
            });
            assertEquals(List.of(Lexer.STRING_NO_TERM), errs.getErrors().stream().map(ErrorList.ErrorInfo::getCode).toList(),
                    text);
        }
    }

    @Test
    public void aSourceThatEndsInAnEscapeOrATemplateExpressionIsReportedOnceAndEndsTheTokens() {
        // the lexer used to read past the end of the source, and failed with NoSuchElementException
        Map<String, String> endings = Map.of(
                "String s = \"abc\\", Lexer.STRING_NO_TERM,
                "String s = $\"abc{x", Lexer.STRING_NO_TERM,
                "Char c = '\\", Lexer.CHAR_NO_TERM);
        endings.forEach((text, code) -> {
            ErrorList errs  = new ErrorList(5);
            Lexer     lexer = new Lexer(new Source(text), errs);
            Await.run("lexing " + text, () -> {
                while (lexer.hasNext()) {
                    lexer.next();
                }
            });
            assertEquals(List.of(code), errs.getErrors().stream().map(ErrorList.ErrorInfo::getCode).toList(), text);
        });
    }

    @Test
    public void testStrings() {
        assertTokens("module Test {String s = \"hello world's!\"; Char ch = 'x';}",
                "IDENTIFIER=module IDENTIFIER=Test L_CURLY " +
                "IDENTIFIER=String IDENTIFIER=s ASN LIT_STRING=hello world's! SEMICOLON " +
                "IDENTIFIER=Char IDENTIFIER=ch ASN LIT_CHAR=120 SEMICOLON R_CURLY");
    }

    /**
     * Assert that the source has the specified tokens, each written as its id and any value, and no errors.
     */
    private static void assertTokens(String source, String expected) {
        ErrorList errlist = new ErrorList(5);
        assertEquals(expected, tokens(source, errlist));
        assertEquals(List.of(), errlist.getErrors());
    }

    private static String tokens(String source, ErrorList errlist) {
        Lexer        lexer  = new Lexer(new Source(source), errlist);
        StringJoiner tokens = new StringJoiner(" ");
        while (lexer.hasNext()) {
            Token token = lexer.next();
            tokens.add(token.getValue() == null ? token.getId().name() : token.getId().name() + '=' + token.getValue());
        }
        return tokens.toString();
    }

    static void lexit(Source source) {
        ErrorList errlist = new ErrorList(5);
        Lexer lexer = new Lexer(source, errlist);

        out("tokens:");
        while (lexer.hasNext()) {
            out(lexer.next());
        }

        out("error list (" + errlist.getSeriousErrorCount()
                + " of " + errlist.getSeriousErrorMax() + ", sev="
                + errlist.getSeverity() + "):");
        List<ErrorList.ErrorInfo> list = errlist.getErrors();
        for (ErrorList.ErrorInfo info : list) {
            out(info);
        }
    }

    static void out(Object o) {
        System.out.println(o);
    }
}
