package org.xvm.compiler;

import org.xvm.asm.ErrorListener;

import org.xvm.compiler.ast.StatementBlock;

import org.xvm.testing.Await;

/**
 * Source with a cursor that a § marks, parsed for partial analysis with the cursor there, as an
 * editor's completion parses it.
 *
 * @param text    the source, without the marker
 * @param source  the source as the parser read it
 * @param cursor  where the marker was, as a position of the source
 * @param tree    what the parser made of it
 */
record PartialParse(String text, Source source, long cursor, StatementBlock tree) {
    /**
     * Parse the marked source, reporting to the listener.
     */
    static PartialParse of(String marked, ErrorListener errs) {
        int at = marked.indexOf('§');
        if (at < 0 || marked.indexOf('§', at + 1) >= 0) {
            throw new IllegalArgumentException("not one cursor marker: " + marked);
        }
        String text   = marked.replace("§", "");
        Source source = new Source(text);
        marked.substring(0, at).chars().forEach(_ -> source.next());
        long cursor = source.getPosition();
        source.reset();
        return new PartialParse(text, source, cursor, parse(Parser.forPartialAnalysis(source, cursor, errs)));
    }

    /**
     * Parse on a thread of the watchdog's, as every parse of the parser's tests does: recovery that
     * never ends fails as a hang.
     */
    static StatementBlock parse(Parser parser) {
        return Await.call(parser::parseSource);
    }
}
