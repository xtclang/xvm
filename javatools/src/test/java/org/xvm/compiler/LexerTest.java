package org.xvm.compiler;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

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
    public void testSimple() {
        lexit("module Test {}");
    }

    @Test
    public void testNumbers() {
        lexit("{0 1 -1 12345 -12345 +12345 .123 -.123 +.123 0.123 -0.123 +0.123}");
    }

    @Test
    public void testBadNumbers() {
        lexit("{+. -. 0. 123.}");
    }

    @Test
    public void testFractionsLeadingZeros() {
        lexit("{0.001 .00001230 0.1 0.000009 0.00 +0.001 +.00001230 +0.1 +0.000009 +0.00 -0.001 -.00001230 -0.1 -0.000009 -0.00}");
    }

    @Test
    public void testENumbers() {
        lexit("{1e10, .123e43, -2.5E-99}");
    }

    @Test
    public void testBinaryExponentsAndFractions() {
        ErrorList errlist = new ErrorList(5);
        Lexer lexer = new Lexer(new Source("{1p10, 0.123p43, -2.5P-99 0x123.ABC 0b001.1001 0o713.415}"), errlist);
        List<Token.Id> ids = new ArrayList<>();
        while (lexer.hasNext()) {
            ids.add(lexer.next().getId());
        }
        assertEquals(List.of(), errlist.getErrors());
        assertEquals(List.of(Token.Id.L_CURLY, Token.Id.LIT_FLOAT, Token.Id.COMMA, Token.Id.LIT_FLOAT, Token.Id.COMMA,
                Token.Id.SUB, Token.Id.LIT_FLOAT, Token.Id.LIT_FLOAT, Token.Id.LIT_FLOAT, Token.Id.LIT_FLOAT,
                Token.Id.R_CURLY), ids);
    }

    @Test
    public void testHexNums() {
        lexit("{0x 0X 0x0 0X0 0x123 0x01 0xAb10 0Xf -0xf -0xE -0X00}");
    }

    @Test
    public void testBinNums() {
        lexit("{0b 0B 0b0 0B0 0b101 0b01 0b00_010 0B1 -0b1111 -0b1110 -0B00 -0b1110_ -0b_1110}");
    }

    @Test
    public void testOctNums() {
        lexit("{0o 0o0 0o123 0o01 0o7710 0o3 -0o771 -0o77 -0o00}");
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
        lexit("module Test {String s = \"hello world's!\"; Char ch = 'x';}");
    }

    static void lexit(String value) {
            lexit(new Source(value));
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
