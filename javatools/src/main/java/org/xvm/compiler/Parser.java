package org.xvm.compiler;

import java.io.File;
import java.io.IOException;
import java.io.Serial;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.jetbrains.annotations.NotNull;

import org.xvm.asm.ErrorList;
import org.xvm.asm.ErrorListener;
import org.xvm.asm.Reporting;
import org.xvm.asm.Version;

import org.xvm.compiler.Token.Id;

import org.xvm.compiler.ast.*;
import org.xvm.compiler.ast.partial.IncompleteDeclarationStatement;
import org.xvm.compiler.ast.partial.IncompleteExpression;
import org.xvm.compiler.ast.partial.IncompleteLocalDeclaration;
import org.xvm.compiler.ast.partial.IncompleteStatement;
import org.xvm.compiler.ast.partial.IncompleteTypeCompositionStatement;
import org.xvm.compiler.ast.partial.PartialSyntax;

import org.xvm.tool.ResourceDir;

import org.xvm.util.Handy;
import org.xvm.util.ListMap;
import org.xvm.util.Severity;

import static java.util.Objects.requireNonNull;

import static org.xvm.asm.ErrorListener.in;

import static org.xvm.asm.ErrorListener.Silence.DISCARD;
import static org.xvm.asm.ErrorListener.silent;

/**
 * A recursive descent parser for Ecstasy source code.
 */
public final class Parser {
    // ----- constructors --------------------------------------------------------------------------

    /**
     * Construct an Ecstasy lexical analyzer.
     *
     * @param source   the source to parse
     * @param errs     the error listener
     */
    public Parser(Source source, @NotNull ErrorListener errs) {
        this(source, requireNonNull(errs, "errs"), null, false, NO_CURSOR);
    }

    /**
     * Create a parser that can retain a trailing incomplete expression statement for explicit
     * partial analysis. Errors are still reported; this does not make the source compilable.
     *
     * @param source    the source snapshot to parse
     * @param errs      the diagnostic listener and abort policy for this parse
     *
     * @return a parser that retains only the explicitly supported incomplete syntax boundaries
     */
    public static Parser forPartialAnalysis(Source source, @NotNull ErrorListener errs) {
        return new Parser(source, requireNonNull(errs, "errs"), null, true, NO_CURSOR);
    }

    /**
     * Retain a supported incomplete statement at a cursor, without truncating the source. The
     * cursor uses a position token obtained from {@link Source#getPosition()} for this text.
     * Supports missing member/call suffixes, typed member prefixes and calls before an existing
     * closing parenthesis at statement and final call-argument boundaries. Cursor-selected syntax
     * need not be malformed; it is inspected as a prefix, without validating the selected
     * operation. Missing call/group/index closers around that operation retain their enclosing
     * syntax at a statement or outer-delimiter boundary; a cursor at EOF also retains
     * unfinished blocks.
     *
     * @param source    the source snapshot to parse
     * @param cursor    the selected position in the owning Source snapshot
     * @param errs      the diagnostic listener and abort policy for this parse
     *
     * @return a parser that retains only the explicitly supported incomplete syntax boundaries
     */
    public static Parser forPartialAnalysis(Source source, long cursor, @NotNull ErrorListener errs) {
        if (cursor == NO_CURSOR) {
            throw new IllegalArgumentException("A source cursor position is required");
        }
        return new Parser(source, requireNonNull(errs, "errs"), null, true, cursor);
    }

    /**
     * Create a temporary lexer that provides a stream of tokens as specified.
     *
     * @param parent  the parent parser
     * @param atoken  the tokens to parse
     */
    protected Parser(Parser parent, Token[] atoken) {
        this(parent.m_source, parent.f_errs.get(), parent.m_lexer.createLexer(atoken), false,
                NO_CURSOR);
    }

    private Parser(Source source, ErrorListener errs, Lexer lexer, boolean fPartialAnalysis,
                   long cursor) {
        if (source == null) {
            throw new IllegalArgumentException("Source required");
        }

        m_source = source;
        f_errs   = new Reporting(errs);
        // Lexical reports and cancellation follow the active speculative attempt.
        ErrorListener lexicalReports = new ErrorListener() {
            @Override
            public void log(ErrorInfo error) {
                f_errs.get().log(error);
            }

            @Override
            public boolean isAbortDesired() {
                return f_errs.get().isAbortDesired();
            }
        };
        m_lexer = lexer == null ? new Lexer(source, lexicalReports) : lexer;

        f_partialAnalysis = fPartialAnalysis;
        f_cursor          = cursor;

        // prime the token stream
        next();
    }

    // ----- parsing -------------------------------------------------------------------------------

    /**
     * Parse the compilation unit.
     *
     * <pre>{@code
     * # a file holds one type composition; the imports and typedefs that precede it belong to it
     * CompilationUnit
     *     CompilationUnitDirectives-opt TypeCompositionStatement
     *
     * CompilationUnitDirectives
     *     CompilationUnitDirective
     *     CompilationUnitDirectives CompilationUnitDirective
     *
     * CompilationUnitDirective
     *     ImportStatement
     *     TypeDefStatement
     * }</pre>
     *
     * <p>Recover at statement/declaration boundaries when possible. Recovered syntax is incomplete;
     * callers must check their listener for errors before entering semantic compilation.
     *
     * @return the top level syntax, possibly omitting malformed statements or declarations
     *
     * @throws CompilerException if a parsing error occurs while parsing the
     *         source code that forces the parser to abandon its progress before
     *         completion
     */
    public StatementBlock parseSource() {
        // parsing can only occur once
        if (!m_fDone) {
            // set the completion flag at this point (in case an exception occurs
            // during parsing
            m_fDone = true;

            long lStart = peek().getStartPosition();
            List<Statement> stmts = parseTypeCompositionComponents(null, new ArrayList<>(), true);
            if (stmts.isEmpty() && !f_errs.get().hasSeriousErrors()) {
                log(Severity.ERROR, NO_TYPE_FOUND, lStart, m_source.getPosition());
            }
            m_root = new StatementBlock(stmts, m_source, lStart,
                    stmts.isEmpty() ? m_source.getPosition() : stmts.getLast().getEndPosition());

            // there shouldn't be more in the file; (note that a zero-length token doesn't count,
            // since it is probably the synthetic closing '}')
            Token next = peek();
            if (next != null && next.getStartPosition() < next.getEndPosition()) {
                log(Severity.ERROR, EXPECTED_EOF, next.getStartPosition(), next.getEndPosition(), next);
            }
        }

        return m_root;
    }

    /**
     * Parse the "implicits.x" file format.
     *
     * @return a Map from String import name to qualified name (as a String[])
     */
    public Map<String, String[]> parseImplicits() {
        Map<String, String[]> imports = new ListMap<>();

        while (!eof()) {
            ImportStatement stmt = parseImportStatement(null);
            imports.put(stmt.getAliasName(), stmt.getQualifiedName());
        }

        // there shouldn't be more in the file; (note that a zero-length token doesn't count,
        // since it is probably the synthetic closing '}')
        Token next = peek();
        if (next != null && next.getStartPosition() < next.getEndPosition()) {
            log(Severity.ERROR, EXPECTED_EOF, next.getStartPosition(), next.getEndPosition(), next);
        }

        return imports;
    }

    /**
     * Quick-scan the source for the name of the module it declares, ignoring everything else.
     *
     * <p>Parser diagnostics from the scan use a {@link ErrorListener.Silence#DISCARD} silence.
     * The module name itself is parsed against a separate listener so a malformed name is not
     * accepted. Lexical diagnostics
     * still use the lexer's original listener; callers performing only this scan should supply
     * a discard listener when constructing the parser.
     *
     * @return the module's dotted name, or null if the source declares no module - or declares
     *         one whose name does not parse
     */
    public String parseModuleNameIgnoreEverythingElse() {
        try (var _ = reportingTo(silent(DISCARD))) {
            while (!eof()) {
                if (match(Id.MODULE) == null) {
                    // not a module declaration; skip it, and give up at the first body we meet,
                    // because a module declaration cannot follow one
                    Id id = current().getId();
                    if (id == Id.L_CURLY || id == Id.R_CURLY) {
                        return null;
                    }
                } else if (!eof()) {
                    String sName = parseModuleName();
                    if (sName != null) {
                        return sName;
                    }
                }
            }
        } catch (RuntimeException _) {
            // a quick scan answers or gives up without propagating parsing failures
        }

        return null;
    }

    /**
     * Parse the qualified name of a module that has just been announced by its keyword.
     *
     * @return the dotted name, or null if it did not parse cleanly
     */
    private String parseModuleName() {
        ErrorList   errs = new ErrorList(ErrorList.FIRST_ERROR);
        List<Token> tokens;
        try (var _ = reportingTo(errs)) {
            tokens = parseQualifiedName();
        }

        return errs.hasSeriousErrors()
                ? null
                : tokens.stream().map(Token::getValueText).collect(Collectors.joining("."));
    }

    /**
     * As part of the runtime (NOT compile-time), parse the name of the class that is in the source.
     *
     * <pre>{@code
     * # not part of doc/bnf.x: the name of a class, as the runtime reads it
     * ClassExpression
     *     AnnotationList-opt ModuleName-opt QualifiedName TypeParameterTypeList-opt ChildClasses-opt Modifiers-opt
     *
     * AnnotationList
     *     AnnotationList Annotation
     *     Annotation
     *
     * Annotation
     *     "@" ClassName ArgumentList-opt       # arguments must be constants
     *
     * ModuleName
     *     QualifiedName ":"
     *
     * ChildClasses
     *     ChildClasses ChildClass
     *     ChildClass
     *
     * ChildClass
     *     "." AnnotationList-opt QualifiedName TypeParameterTypeList-opt
     *
     * ClassModifiers
     *     ClassModifiers ClassModifier
     *     ClassModifier
     *
     * ClassModifier
     *     "[" DimIndicators-opt "]"
     *     "..."
     * }</pre>
     *
     * <p>In the above BNF, the definitions are custom to this method, except for ArgumentList,
     * DimIndicators, and QualifiedName
     *
     * @return the TypeExpression for the class that is parsed, or null
     */
    public TypeExpression parseClassExpression() {
        TypeExpression exprResult = null;
        do {
            List<AnnotationExpression> annotations = null;
            AnnotationExpression       annotation;
            while ((annotation = parseAnnotation(false)) != null) {
                if (annotations == null) {
                    annotations = new ArrayList<>();
                }
                annotations.add(annotation);
            }

            List<Token> moduleNames = null;
            List<Token> classNames  = parseQualifiedName();
            if (exprResult == null && match(Id.COLON) != null) {
                moduleNames = classNames;
                classNames  = parseQualifiedName(false);
            }

            List<TypeExpression> params = parseTypeParameterTypeList(false, true);

            if (exprResult == null) {
                exprResult = new NamedTypeExpression(moduleNames, classNames, params, prev().getEndPosition());
            } else {
                exprResult = new NamedTypeExpression(exprResult, classNames, params, prev().getEndPosition());
            }

            if (annotations != null) {
                for (int i = annotations.size() - 1; i >= 0; --i) {
                    exprResult = new AnnotatedTypeExpression(annotations.get(i), exprResult);
                }
            }
        } while (match(Id.DOT) != null);

        // parse modifiers
        while (!eof()) {
            expect(Id.L_SQUARE);
            int cExplicitDims = 0;
            while (match(Id.R_SQUARE) == null) {
                if (cExplicitDims > 0) {
                    expect(Id.COMMA);
                }
                expect(Id.COND);
                ++cExplicitDims;
            }
            exprResult = new ArrayTypeExpression(exprResult, cExplicitDims, prev().getEndPosition());
        }

        return exprResult;
    }

    /**
     * Parse a type declaration
     *
     * <pre>{@code
     * # only a module has a qualified name
     * TypeCompositionStatement
     *     Modifiers-opt "module" QualifiedName TypeParameterList-opt ParameterList-opt Compositions-opt TypeCompositionBody
     *     Modifiers-opt Category Name TypeParameterList-opt ParameterList-opt Compositions-opt TypeCompositionBody
     *
     * Category
     *     "package"
     *     "class"
     *     "interface"
     *     "service"
     *     "const"
     *     "enum"
     *     "annotation"
     *     "mixin"
     *
     * # note: the parser does not read conditional compositions or components, such as an "if" around
     * #       "import" compositions
     * Compositions
     *     Composition
     *     Compositions Composition
     *
     * Composition
     *     "extends" ExtendsList
     *     "implements" ImplementsList
     *     "delegates" DelegatesList
     *     "incorporates" IncorporatesList
     *     "into" ExtendedTypeExpression
     *     "import" ImportModifier-opt QualifiedName VersionRequirement-opt ResourceProvider-opt
     *     "default" "(" Expression ")"
     *
     * # note: EnumBody is only valid (and is not actually optional) for the "enum" category, but that
     * # check can be deferred to a syntactic or semantic analysis phase
     * # note: an empty body is rare, but does occur e.g. "package x import ..", and simple classes
     * # with constructors specified in the type composition e.g. "const Point(Int x, Int y);"
     * TypeCompositionBody
     *     "{" EnumBody "}"
     *     "{" TypeCompositionComponents-opt "}"
     *     ";"
     * }</pre>
     *
     * @return a TypeDeclaration
     */
    TypeCompositionStatement parseTypeCompositionStatement() {
        Token doc       = takeDoc();
        long  lStartPos = peek().getStartPosition();

        // modifiers (including annotations)
        List<Token>                modifiers   = null;
        List<AnnotationExpression> annotations = null;

        List[] twoLists = parseModifiers();
        if (twoLists != null) {
            // note to self: this language needs multiple return values
            modifiers   = twoLists[0];
            annotations = twoLists[1];
        }

        return parseTypeDeclarationStatementAfterModifiers(lStartPos, null, doc, modifiers, annotations);
    }

    /**
     * (This is just a continuation of the above method.)
     */
    TypeCompositionStatement parseTypeDeclarationStatementAfterModifiers(long lStartPos,
                Expression exprCondition, Token doc, List<Token> modifiers,
                List<AnnotationExpression> annotations) {
        // category & name
        Token category;
        Token name;
        List<Token> qualified = null;
        if (       (category = match(Id.PACKAGE   )) != null
                || (category = match(Id.CLASS     )) != null
                || (category = match(Id.INTERFACE )) != null
                || (category = match(Id.SERVICE   )) != null
                || (category = match(Id.CONST     )) != null
                || (category = match(Id.ENUM      )) != null
                || (category = match(Id.ANNOTATION)) != null
                || (category = match(Id.MIXIN     )) != null) {
            name = expect(Id.IDENTIFIER);
        } else {
            category  = expect(Id.MODULE);
            qualified = parseQualifiedName();
            name      = qualified.get(0);
        }

        Mark header = mark();
        List<Parameter> typeParams = null;
        List<Parameter> constructorParams;
        List<CompositionNode> compositions;
        try {
            typeParams        = parseTypeParameterList(false, true);
            constructorParams = parseParameterList(false);
            compositions      = parseCompositions(true);
        } catch (IncompleteHeader error) {
            return retainTypeDeclaration(header, lStartPos, category, name, qualified,
                    List.of(error.site), error.withFormals(typeParams));
        } catch (CompilerException error) {
            return retainTypeDeclaration(header, lStartPos, category, name, qualified, List.of(), error);
        }

        // TypeCompositionBody
        StatementBlock body = null;
        long           lEndPos;
        if (peek(Id.L_CURLY)) {
            body    = parseTypeCompositionBody(category);
            lEndPos = body.getEndPosition();
        } else {
            lEndPos = prev().getEndPosition();
            expect(Id.SEMICOLON);
        }

        return new TypeCompositionStatement(m_source, lStartPos, lEndPos, exprCondition, modifiers,
                annotations, category, name, qualified, typeParams, constructorParams, compositions,
                body, doc);
    }

    /**
     * Parse any compositions found, but do not handle any conditional statements.
     *
     * @return a list of compositions
     */
    List<CompositionNode> parseCompositions(boolean header) {
        List<CompositionNode> compositions = new ArrayList<>();
        while (true) {
            // the keywords below require "match()" to extract them, because they are context
            // sensitive
            Token keyword;
            if ((keyword = match(Id.EXTENDS)) != null) {
                do {
                    TypeExpression   type = header ? parseDeclarationType(true) : parseExtendedTypeExpression();
                    List<Expression> args = parseArgumentList(false, false, false);
                    compositions.add(new CompositionNode.Extends(null, keyword, type, args,
                            prev().getEndPosition()));
                } while (match(Id.COMMA) != null);
            } else if ((keyword = match(Id.IMPLEMENTS)) != null) {
                do {
                    compositions.add(new CompositionNode.Implements(null, keyword,
                            header ? parseDeclarationType(true) : parseExtendedTypeExpression()));
                } while (match(Id.COMMA) != null);
            } else if ((keyword = match(Id.DELEGATES)) != null) {
                do {
                    TypeExpression type = header ? parseDeclarationType(true) : parseExtendedTypeExpression();
                    expect(Id.L_PAREN);
                    Expression expr = parseExpression();
                    Token tokEnd = expect(Id.R_PAREN);
                    compositions.add(new CompositionNode.Delegates(null, keyword, type,
                            expr, tokEnd.getEndPosition()));
                } while (match(Id.COMMA) != null);
            } else if ((keyword = match(Id.INCORPORATES)) != null) {
                // "incorporates" IncorporatesFinish
                // IncorporatesFinish
                //     "conditional" QualifiedName TypeParameterList ArgumentList-opt
                //     TypeExpression ArgumentList-opt
                do {
                    TypeExpression  type        = null;
                    List<Parameter> constraints = null;
                    if (match(Id.CONDITIONAL) == null) {
                        type = header ? parseDeclarationType() : parseTypeExpression();
                    } else {
                        do {
                            // parse the type parameter list e.g. "<Key extends Int, Value>",
                            // and turn it into a type parameter name list e.g. "<Key, Value>"
                            List<Token>          names      = parseQualifiedName();
                            List<Parameter>      params     = parseTypeParameterList(type == null);
                            List<TypeExpression> paramnames = null;
                            if (params != null) {
                                if (constraints == null) {
                                    constraints = params;
                                } else {
                                    constraints.addAll(params);
                                }

                                paramnames = new ArrayList<>();
                                for (Parameter param : params) {
                                    Token       tokName       = param.getNameToken();
                                    List<Token> listParamName = Collections.singletonList(tokName);
                                    paramnames.add(new NamedTypeExpression(null, listParamName,
                                            null, null, null, tokName.getEndPosition()));
                                }
                            }

                            type = type == null
                                    ? new NamedTypeExpression(null, names, null, null, paramnames, prev().getEndPosition())
                                    : new NamedTypeExpression(type, names, paramnames, prev().getEndPosition());
                        } while (match(Id.DOT) != null);
                    }

                    List<Expression> args = parseArgumentList(false, false, false);
                    compositions.add(new CompositionNode.Incorporates(null, keyword, type, args, constraints));
                } while (match(Id.COMMA) != null);
            } else if ((keyword = match(Id.INTO)) != null) {
                compositions.add(new CompositionNode.Into(null, keyword,
                        header ? parseDeclarationType(true) : parseExtendedTypeExpression()));
            } else { // not context-sensitive keywords
                switch (peek().getId()) {
                case IMPORT: {
                    keyword = current();
                    Token modifier;
                    if (   (modifier = match(Id.EMBEDDED)) != null
                        || (modifier = match(Id.REQUIRED)) != null
                        || (modifier = match(Id.DESIRED)) != null
                        || (modifier = match(Id.OPTIONAL)) != null) {}

                    List<Token>           names    = parseQualifiedName();
                    NamedTypeExpression   module   = new ModuleTypeExpression(names);
                    List<VersionOverride> versions = parseVersionRequirement(false);

                    List<Parameter>     injects  = parseResourceList();
                    NamedTypeExpression injector = null;
                    if (match(Id.USING, (injects != null)) != null) {
                        injector = parseNamedTypeExpression(null);
                    }
                    compositions.add(new CompositionNode.Import(null, keyword, modifier,
                            module,versions, injects, injector, prev().getEndPosition()));
                }
                break;

                case DEFAULT: {
                    keyword = expect(Id.DEFAULT);
                    expect(Id.L_PAREN);
                    compositions.add(new CompositionNode.Default(null, keyword,
                            parseExpression(), expect(Id.R_PAREN).getEndPosition()));
                }
                break;

                default:
                    return compositions;
                }
            }
        }
    }

    /**
     * Parse the body of a type composition, including support for enum bodies.
     *
     * <pre>{@code
     * EnumBody
     *     EnumList EnumBodyFinish-opt
     *
     * EnumList
     *     Enums ","-opt
     *
     * Enums
     *     Enum
     *     Enums "," Enum
     *
     * EnumBodyFinish
     *     ";" TypeCompositionComponents-opt
     *
     * Enum
     *     Annotations-opt Name TypeParameterTypeList-opt ArgumentList-opt AnonClassBody-opt
     * }</pre>
     *
     * @return
     */
    StatementBlock parseTypeCompositionBody(Token category) {
        List<Statement> stmts = new ArrayList<>();
        Token tokLCurly = expect(Id.L_CURLY);
        if (category.getId() == Id.ENUM) {
            do {
                Token doc = takeDoc();

                long lStartPos = peek().getStartPosition();

                // annotations
                List<AnnotationExpression> annotations = null;
                while (true) {
                    AnnotationExpression annotation = parseAnnotation(false);
                    if (annotation == null) {
                        break;
                    }
                    if (annotations == null) {
                        annotations = new ArrayList<>();
                    }
                    annotations.add(annotation);
                }

                // name
                Token name = expect(Id.IDENTIFIER);

                // optional type parameters
                List<TypeExpression> typeParams = parseTypeParameterTypeList(false, true);

                // argument list
                List<Expression> args = parseArgumentList(false, false, false);

                StatementBlock body = null;
                if (match(Id.L_CURLY) != null) {
                    Token tokLCurly2 = prev();
                    body = new StatementBlock(parseTypeCompositionComponents(null, new ArrayList<>(), false),
                            tokLCurly2.getStartPosition(), prev().getEndPosition());
                }

                long lEndPos = prev().getEndPosition();

                stmts.add(new TypeCompositionStatement(annotations, name, typeParams, args, body,
                        doc, lStartPos, lEndPos));
            } while (match(Id.COMMA) != null && !peek(Id.SEMICOLON) && !peek(Id.R_CURLY));

            if (!peek(Id.R_CURLY)) {
                expect(Id.SEMICOLON);
            }
        }

        return new StatementBlock(parseTypeCompositionComponents(null, stmts, false),
                tokLCurly.getStartPosition(), prev().getEndPosition());
    }

    /**
     * Parse the components of a type composition.
     *
     * <pre>{@code
     * TypeCompositionComponents
     *     TypeCompositionComponent
     *     TypeCompositionComponents TypeCompositionComponent
     *
     * TypeCompositionComponent
     *     AccessModifier-opt TypeDefStatement
     *     ImportStatement
     *     TypeCompositionStatement
     *     PropertyDeclarationStatement
     *     MethodDeclarationStatement
     * }</pre>
     *
     * @return a list of statements
     */
    List<Statement> parseTypeCompositionComponents(Expression exprCondition, List<Statement> stmts,
                                                   boolean fFileLevel) {
        boolean fFoundType = false;
        while (!atBlockEnd(fFileLevel)) {
            Mark statementStart = mark();
            try {
                Statement stmt;
                switch (peek().getId()) {
                case IMPORT:
                    stmt = parseImportStatement(exprCondition);
                    break;

                case TYPEDEF:
                    stmt = parseTypeDefStatement(exprCondition, null);
                    break;

                default: {
                    Token start = peek();

                    stmt = parseTypeCompositionComponent(exprCondition, false);
                    fFoundType = true;

                    if (fFileLevel) {
                        // module cannot have any statements before it in the source
                        if (stmt instanceof TypeCompositionStatement stmtType) {
                            if (stmtType.getCategory().getId() == Id.MODULE && !stmts.isEmpty()) {
                                if (stmts.stream().allMatch(ImportStatement.class::isInstance)) {
                                    // transfer the imports from outside the module body to inside
                                    // the module body
                                    stmtType.ensureBody().getStatements().addAll(0, stmts);
                                    stmts.clear();
                                } else {
                                    log(Severity.ERROR, MODULE_NOT_ROOT, start.getStartPosition(),
                                            start.getEndPosition());
                                }
                            }
                        } else {
                            log(Severity.ERROR, NO_TYPE_FOUND, start.getStartPosition(),
                                    start.getEndPosition());
                        }
                    }
                    break;
                }
                }

                stmts.add(stmt);
                if (stmt instanceof MethodDeclarationStatement method) {
                    MethodDeclarationStatement stmtFinally = method.getConstructorFinally();
                    if (stmtFinally != null) {
                        stmts.add(stmtFinally);
                    }
                }

                if (fFileLevel && fFoundType) {
                    // at the file level, there is nothing after the outermost type's conclusion
                    break;
                }
            } catch (CompilerException e) {
                recoverStatement(statementStart, e);
            }
        }

        return stmts;
    }

    /**
     * Parse the components of a type composition.
     *
     * <pre>{@code
     * TypeCompositionComponent
     *     AccessModifier-opt TypeDefStatement
     *     ImportStatement
     *     TypeCompositionStatement
     *     PropertyDeclarationStatement
     *     MethodDeclarationStatement
     * }</pre>
     *
     * <p>And if other statements are allowed:
     *
     * <pre>{@code
     * Statement
     *     ...
     *     VariableDeclaration ";"
     *     Assignment ";"
     *     ...
     *     Expression ";"    # for parsing purposes (compilation will only allow specific expression forms)
     *
     * # T0D0 CP trailing comma support in the parenthesized forms (the parser takes none there yet)
     * VariableDeclaration
     *     VariableTypeExpression VariableName VariableInitializerFinish-opt
     *     "(" OptionalDeclarations "," OptionalDeclaration ")" "=" Expression
     *     "(" OptionalDeclarations "," OptionalDeclaration ")" ":=" Expression
     *
     * VariableInitializerFinish
     *     "=" Expression
     *
     * Assignment
     *     Assignee AssignmentOperator Expression
     *
     * # T0D0 CP trailing comma support (the parser takes none here yet)
     * Assignee
     *     Assignable
     *     "(" AssignableList "," Assignable ")"
     *
     * AssignableList
     *     Assignable
     *     AssignableList "," Assignable
     *
     * # Assignable turns out to be just an Expression that meets certain requirements, i.e. one that ends
     * # with a Name or an ArrayIndexes
     * Assignable
     *     Name
     *     TernaryExpression "." Name
     *     TernaryExpression ArrayIndexes
     * }</pre>
     *
     *
     * @param exprCondition  the condition applying to this composition component, or null
     * @param fInMethod      pass true to allow parsing of an expression statement, a variable
     *                       declaration statement (almost the same syntax as a property), or an
     *                       assignment statement
     *
     * @return a StatementBlock
     */
    Statement parseTypeCompositionComponent(Expression exprCondition, boolean fInMethod) {
        // if this is inside a method, there shouldn't be a conditional; that would be handled by
        // an enclosing "if" statement instead
        assert !(fInMethod && exprCondition != null);

        Token doc       = takeDoc();
        long  lStartPos = peek().getStartPosition();

        // constant starts with "static" (a modifier)
        // method starts with annotations/modifiers
        // property starts with annotations/modifiers
        // type-composition starts with annotations/modifiers
        List<Token>                modifiers   = null;
        List<AnnotationExpression> annotations = null;

        List[] twoLists = parseModifiers(true);
        if (twoLists != null) {
            // note to self: this language needs multiple return values
            modifiers   = twoLists[0];
            annotations = twoLists[1];
        }

        // both constant and property have a TypeExpression next
        // method has "TypeVariableList-opt ReturnList" next (so "<" is a give-away)
        // - ReturnList could be either a TypeExpression or a "(", so "(" is a give-away
        // type-composition has a category keyword next
        switch (peek().getId()) {
        case TYPEDEF:
            // evaluate annotations
            if (annotations != null) {
                for (AnnotationExpression annotation : annotations) {
                    annotation.log(f_errs.get(), Severity.ERROR, Compiler.ANNOTATION_UNEXPECTED);
                }
            }

            // evaluate modifiers looking for an access modifier
            Token tokAccess = null;
            if (modifiers != null) {
                for (Token modifier : modifiers) {
                    switch (modifier.getId()) {
                    case PUBLIC:
                    case PROTECTED:
                    case PRIVATE:
                        if (tokAccess == null) {
                            tokAccess = modifier;
                            break;
                        }
                        // fall through
                    default:
                        modifier.log(f_errs.get(), m_source, Severity.ERROR, Compiler.KEYWORD_UNEXPECTED,
                                modifier.getValueText());
                        break;
                    }
                }
            }

            return parseTypeDefStatement(exprCondition, tokAccess);

        case COMP_LT:
        case CONDITIONAL:
        case VOID: {
            // it's definitely a method or a function
            Mark header = mark();
            List<Parameter> typeVars = null;
            try {
                typeVars = peek(Id.COMP_LT) ? parseTypeParameterList(true, true) : null;
                Token conditional = match(Id.CONDITIONAL);
                List<Parameter> returns = parseDeclarationReturns();
                Token name = expect(Id.IDENTIFIER);
                return parseMethodDeclarationAfterName(lStartPos, exprCondition, doc,
                        modifiers, annotations, typeVars, conditional, returns, name);
            } catch (IncompleteHeader error) {
                return retainDeclaration(header, lStartPos, null, IncompleteDeclarationStatement.Kind.METHOD,
                        List.of(error.site), error.withFormals(typeVars));
            }
        }

        case CONSTRUCT: {
            if (fInMethod) {
                // it is a method invocation
                Statement stmt = new ExpressionStatement(parseExpression());
                expect(Id.SEMICOLON);
                return stmt;
            }

            Token keyword = expect(Id.CONSTRUCT);
            return parseMethodDeclarationAfterName(lStartPos, exprCondition, doc,
                    modifiers, annotations, null, null, null, keyword);
        }

        case ASSERT: {
            assert !fInMethod;

            Token keyword = expect(Id.ASSERT);
            return parseMethodDeclarationAfterName(lStartPos, exprCondition, doc,
                    modifiers, annotations, null, null, null, keyword);
        }

        case L_PAREN: {
            if (!fInMethod && f_cursor != NO_CURSOR) {
                // Outside a method this is declaration syntax, not a tuple value. Probe the
                // type grammar without letting a discarded interpretation publish diagnostics.
                Mark header = mark();
                var branch = f_errs.get().branch(null);
                try (var _ = reportingTo(branch)) {
                    parseDeclarationReturns();
                } catch (IncompleteHeader error) {
                    branch.merge();
                    return retainDeclaration(header, lStartPos, null, IncompleteDeclarationStatement.Kind.METHOD,
                            List.of(error.site), error);
                } catch (CompilerException _) {
                    // The ordinary declaration grammar below owns non-cursor failures.
                }
                restore(header);
            }
            // it's a property or a method, but the property type is parenthesized (odd!) or
            // the method return types (with optional names) are parenthesized (multi-return),
            // which means that to know it's a method, we have to find one of:
            //  - a list of types inside the parenthesis;
            //  - a type followed by a name inside the parenthesis; or
            //  - a '<' or '(' after the name.
            //
            // additionally, if we're inside a method, it could be a multi-assignment (tuple
            // result), a variable declaration starting with a parenthesized type (odd!), or
            // just an expression.

            // start by assuming it's a parenthesized list of types and/or type/name combos
            Mark             mark      = mark();
            List<Expression> listExpr  = new ArrayList<>();
            List<Token>      listName  = new ArrayList<>();
            boolean          fAnyNames = false;

            // TODO CP REVIEW this for type parsing changes
            Token start = expect(Id.L_PAREN);
            do {
                Expression exprType = null;
                Token      tokType  = matchVarOrVal();
                if (tokType != null) {
                    if (peekNameOrAny()) {
                        exprType = new VariableTypeExpression(tokType);
                    } else {
                        // var and val are not reserved keywords; they are context sensitive types
                        putBack(tokType);
                    }
                }

                if (exprType == null) {
                    exprType = parseExtendedExpression();
                }
                listExpr.add(exprType);

                Token tokName = matchNameOrAny();
                fAnyNames |= tokName != null;
                listName.add(tokName);
            } while (match(Id.COMMA) != null);

            // if the next thing is not the closing parenthesis, then we _might_ be on the
            // right path
            if (match(Id.R_PAREN) != null) {
                // if the next token is an assignment operator, then this is a multi
                // declaration/assignment
                Token tokAssign;
                if (fInMethod && modifiers == null
                        && ((tokAssign = match(Id.ASN)) != null || (tokAssign = match(Id.COND_ASN)) != null)) {
                    // compile as multiple assignment (and possible variable declarations)
                    int cLVals = listExpr.size();
                    if (cLVals <= 1) {
                        log(Severity.ERROR, NOT_MULTI_ASN, start.getStartPosition(), peek().getEndPosition());
                        throw new CompilerException("multi assignment has only " + cLVals + " l-values");
                    }

                    Expression value = parseExpression();
                    expect(Id.SEMICOLON);

                    // build a list of LValues
                    List<AstNode> listLVals = new ArrayList<>(cLVals);
                    for (int i = 0; i < cLVals; ++i) {
                        Expression expr    = listExpr.get(i);
                        Token      tokName = listName.get(i);
                        if (tokName == null) {
                            if (expr.isLValueSyntax()) {
                                listLVals.add(expr);
                            } else {
                                expr.log(f_errs.get(), Severity.ERROR, NOT_ASSIGNABLE);
                            }
                        } else {
                            listLVals.add(new VariableDeclarationStatement(
                                    expr.toTypeExpression(), tokName, false));
                        }
                    }

                    return new AssignmentStatement(new MultipleLValueStatement(listLVals), tokAssign, value);
                }

                // if there were any names, then this must be a method declaration; if there
                // were multiple expressions, then this must be a method declaration; if there
                // were no names, and only one expression, then it could still be a method
                // declaration (but that can be handled more easily by dropping through to the
                // default handling)
                if (fAnyNames || listExpr.size() > 1) {
                    int cReturns = listExpr.size();
                    List<Parameter> returns = new ArrayList<>(cReturns);
                    for (int i = 0; i < cReturns; ++i) {
                        Expression expr    = listExpr.get(i);
                        Token      tokName = listName.get(i);
                        returns.add(new Parameter(expr.toTypeExpression(), tokName));
                    }
                    return parseMethodDeclarationAfterName(lStartPos, exprCondition, doc,
                            modifiers, annotations, null, null, returns, expect(Id.IDENTIFIER));
                }
            }

            restore(mark);
        }
        // fall through
        default:
            Token category;
            if (       (category = match(Id.MODULE    )) != null
                    || (category = match(Id.PACKAGE   )) != null
                    || (category = match(Id.CLASS     )) != null
                    || (category = match(Id.INTERFACE )) != null
                    || (category = match(Id.SERVICE   )) != null
                    || (category = match(Id.CONST     )) != null
                    || (category = match(Id.ENUM      )) != null
                    || (category = match(Id.ANNOTATION)) != null
                    || (category = match(Id.MIXIN     )) != null) {
                putBack(category);
                if (fInMethod && (category.getId() == Id.MODULE || category.getId() == Id.PACKAGE)) {
                    log(Severity.ERROR, NO_TOP_LEVEL, peek().getStartPosition(), peek().getEndPosition());
                }
                // it's definitely a type composition
                return parseTypeDeclarationStatementAfterModifiers(lStartPos, exprCondition, doc,
                                                                   modifiers, annotations);
            }

        // the following two case options are listed here solely for doc purposes; while they
        // can be "matched", they cannot be "peeked" (because they're context sensitive)
        case VAL:
        case VAR: {
            Token tokType = matchVarOrVal();
            if (tokType != null) {
                if (!fInMethod) {
                    Token tok = current();
                    log(Severity.ERROR, NO_TYPE_FOUND, tok.getStartPosition(), tok.getEndPosition());
                    throw new CompilerException("var or val keyword outside of method");
                }

                var missingName = declarationNameSlot(new VariableTypeExpression(tokType));
                if (missingName.isPresent() && peek(Id.ASN)) {
                    current();
                    Expression initializer = parseExpression();
                    expect(Id.SEMICOLON);
                    logIncomplete();
                    return new IncompleteLocalDeclaration(missingName.orElseThrow(),
                            initializer, prev().getEndPosition());
                }
                Token tokName = matchNameOrAny();
                if (tokName == null) {
                    // var and val are not reserved keywords; they are context sensitive types
                    putBack(tokType);
                } else {
                    VariableTypeExpression       typeDecl = new VariableTypeExpression(tokType);
                    VariableDeclarationStatement stmtDecl = new VariableDeclarationStatement(typeDecl, tokName, false);
                    Token                        op       = match(Id.ASN);
                    Expression                   value    = parsePartialValue();
                    AssignmentStatement          stmtAsn  = new AssignmentStatement(stmtDecl, op, value);
                    finishValueStatement(value);
                    return stmtAsn;
                }
            }

            TypeExpression type;
            if (fInMethod && modifiers == null && annotations == null) {
                Expression expr = parseExpression();
                Statement  stmt = parsePossibleExpressionOrAssignmentStatement(expr);
                if (stmt != null) {
                    return stmt;
                }

                type = expr.toTypeExpression();
            } else {
                Mark header = mark();
                try {
                    type = parseDeclarationType();
                } catch (IncompleteHeader e) {
                    Token name = matchNameOrAny();
                    var kind = peek(Id.L_PAREN) ? IncompleteDeclarationStatement.Kind.METHOD
                            : IncompleteDeclarationStatement.Kind.PROPERTY;
                    return retainDeclaration(header, lStartPos, name, kind, List.of(e.site), e);
                }
            }

            if (type instanceof BadTypeExpression) {
                log(Severity.ERROR, NO_TYPE_FOUND, lStartPos, m_token.getStartPosition());
            }

            // it's a constant, property, or method
            if (!fInMethod) {
                var missingName = declarationNameSlot(type);
                if (missingName.isPresent()) {
                    logIncomplete();
                    return retainDeclaration(mark(), lStartPos, null, IncompleteDeclarationStatement.Kind.PROPERTY,
                            List.of(missingName.orElseThrow()), new CompilerException("Missing declaration name"));
                }
            }
            Token name = expectNameOrAny();
            if (peek(Id.COMP_LT) || peek(Id.L_PAREN)) {
                // '<' indicates redundant return type list
                // '(' indicates parameters
                return parseMethodDeclarationAfterName(lStartPos, exprCondition, doc, modifiers,
                        annotations, null, null, Collections.singletonList(new Parameter(type)), name);
            } else {
                if (fInMethod && modifiers == null) {
                    return parseVariableDeclarationAfterName(annotations, type, name);
                }

                // it's a property
                return parsePropertyDeclarationFinish(lStartPos, exprCondition, doc, modifiers, annotations, type, name);
            }
        }
        }
    }

    /**
     * Given the specified expression and the current point in the parsing stream, generate a
     * statement if the expression is supposed to be an expression statement, or if we're in the
     * middle of an assignment statement.
     *
     * @param expr  an expression that was parsed at the beginning of a statement
     *
     * @return a expression statement, an assignment statement, or null
     */
    Statement parsePossibleExpressionOrAssignmentStatement(Expression expr) {
        switch (peek().getId()) {
        case SEMICOLON:
            expect(Id.SEMICOLON);
            return new ExpressionStatement(expr);

        case ASN:
        case ADD_ASN:
        case SUB_ASN:
        case MUL_ASN:
        case DIV_ASN:
        case MOD_ASN:
        case SHL_ASN:
        case SHR_ASN:
        case USHR_ASN:
        case BIT_AND_ASN:
        case BIT_OR_ASN:
        case BIT_XOR_ASN:
        case COND_ASN:
        case COND_AND_ASN:
        case COND_OR_ASN:
        case COND_NN_ASN:
        case COND_ELSE_ASN: {
            Token               op    = current();
            Expression          value = op.getId() == Id.ASN ? parsePartialValue() : parseExpression();
            AssignmentStatement stmt  = new AssignmentStatement(expr, op, value);
            finishValueStatement(value);
            return stmt;
        }
        }

        if (isMissingStatementSemicolon()) {
            long lPos = expr.getEndPosition();
            if (!containsCursorHole(expr)) {
                log(Severity.ERROR, MISSING_SEMICOLON, lPos, lPos);
            }
            return new ExpressionStatement(expr);
        }

        // what is being typed at the end of a line ends its statement there; the later line is the
        // next one
        if (containsCursorHole(expr) && !eof()
                && Source.calculateLine(peek().getStartPosition()) > Source.calculateLine(expr.getEndPosition())) {
            return new ExpressionStatement(expr);
        }

        return null;
    }

    /**
     * @return true iff the current token starts a new statement or closes the current block, so the
     *         expression that preceded it is missing its statement-terminating semicolon
     */
    boolean isMissingStatementSemicolon() {
        return switch (peek().getId()) {
            case ASSERT,
                 ASSERT_ARG,
                 ASSERT_BOUNDS,
                 ASSERT_DBG,
                 ASSERT_ONCE,
                 ASSERT_RND,
                 ASSERT_TEST,
                 ASSERT_TODO,
                 BREAK,
                 CONTINUE,
                 DO,
                 FOR,
                 IF,
                 IMPORT,
                 L_CURLY,
                 R_CURLY,
                 RETURN,
                 SWITCH,
                 TRY,
                 TYPEDEF,
                 USING,
                 WHILE -> true;

            default -> false;
        };
    }

    /**
     * Finish the parsing of a variable declaration statement, starting right after the name.
     *
     * @param annotations  list of annotations or null
     * @param type         the type of the variable
     * @param name         the name of the variable
     *
     * @return a VariableDeclarationStatement
     */
    Statement parseVariableDeclarationAfterName(List<AnnotationExpression> annotations,
                                                TypeExpression type, Token name) {
        Expression value = null;
        Token      op    = match(Id.ASN);
        if (op != null) {
            value = parsePartialValue();
        }
        finishValueStatement(value);

        // apply any annotations to the variable type; "@A @B @C T" is "@A of (@B of (@C of T))"
        if (annotations != null) {
            for (int i = annotations.size() - 1; i >= 0; --i) {
                AnnotationExpression annotation = annotations.get(i);
                type = new AnnotatedTypeExpression(annotation, type);
            }
        }

        Statement stmt = new VariableDeclarationStatement(type, name, value == null);
        if (value != null) {
            stmt = new AssignmentStatement(stmt, op, value);
        }
        return stmt;
    }

    /**
     * <pre>{@code
     * MethodDeclarationStatement
     *     Modifiers-opt TypeParameterList-opt MethodIdentity ParameterList MethodDeclarationFinish
     *
     * # "assert" names a validator, which checks the state of a newly constructed object
     * MethodIdentity
     *     "construct"
     *     "assert"
     *     "conditional"-opt ReturnList Name RedundantReturnSpecifier-opt
     *
     * RedundantReturnSpecifier
     *     TypeParameterTypeList
     *
     * # only a constructor has a "finally" block
     * MethodDeclarationFinish
     *     ";"
     *     "=" Expression ";"
     *     StatementBlock
     *     StatementBlock "finally" StatementBlock
     * }</pre>
     *
     * @return a method declaration, or retained incomplete header syntax after a parse error
     */
    Statement parseMethodDeclarationAfterName(long lStartPos, Expression exprCondition,
            Token doc, List<Token> modifiers, List<AnnotationExpression> annotations,
            List<Parameter> typeVars, Token conditional, List<Parameter> returns, Token name) {
        Mark header = mark();
        List<TypeExpression> redundantReturns;
        List<Parameter> params;
        try {
            redundantReturns = parseTypeParameterTypeList(false, true);
            params = parseParameterList(true);
        } catch (IncompleteHeader e) {
            // This incomplete method has no registered type parameters or own scope yet.
            return retainDeclaration(header, lStartPos, name, IncompleteDeclarationStatement.Kind.METHOD,
                    List.of(e.site), e.withFormals(typeVars));
        } catch (CompilerException e) {
            return retainDeclaration(header, lStartPos, name, IncompleteDeclarationStatement.Kind.METHOD,
                    List.of(), e);
        }
        long           lEndPos = prev().getEndPosition();
        StatementBlock body;
        switch (peek().getId()) {
        case SEMICOLON:
            body = null;
            expect(Id.SEMICOLON);
            break;
        case ASN:
            Token eq = expect(Id.ASN);
            Expression expr = parseExpression();
            finishValueStatement(expr);
            ReturnStatement stmt = new ReturnStatement(eq, expr);
            body = new StatementBlock(Arrays.asList(stmt), stmt.getStartPosition(),
                                                           prev().getEndPosition());
            break;
        default:
            body = parseStatementBlock();
            break;
        }

        Token          tokFinally  = null;
        StatementBlock stmtFinally = null;
        if (body != null) {
            // check for "constructor finally" block
            if (name.getId() == Id.CONSTRUCT && (tokFinally = match(Id.FINALLY)) != null) {
                stmtFinally = parseStatementBlock();
                lEndPos = stmtFinally.getEndPosition();
            } else {
                lEndPos = body.getEndPosition();
            }
        }

        return new MethodDeclarationStatement(lStartPos, lEndPos, exprCondition, modifiers,
                annotations, typeVars, conditional, returns, name, redundantReturns, params,
                body, tokFinally, stmtFinally, doc);
    }

    /**
     * Parse the remainder of a property statement.
     *
     * <pre>{@code
     * PropertyDeclarationFinish
     *     ";"
     *     PropertyDeclarationInitialValue
     *     "." Name ParameterList "=" Expression ";"
     *     "." Name ParameterList StatementBlock PropertyDeclarationInitialValue-opt
     *     AnonClassBody PropertyDeclarationInitialValue-opt
     *
     * PropertyDeclarationInitialValue
     *     "=" Expression ";"
     * }</pre>
     *
     * @return a StatementBlock
     */
    PropertyDeclarationStatement parsePropertyDeclarationFinish(long lStartPos,
            Expression exprCondition, Token doc, List<Token> modifiers,
            List<AnnotationExpression> annotations, TypeExpression type, Token name) {
        StatementBlock body       = null;
        long           lEndPos    = prev().getEndPosition();
        boolean        fNeedsSemi = false;
        if (match(Id.DOT) != null) {
            // "." Name Parameters MethodBody
            Token           methodName = expect(Id.IDENTIFIER);
            List<Parameter> params     = parseParameterList(true);
            StatementBlock  block;
            Token           eq         =  match(Id.ASN);
            if (eq != null) {
                Expression expr = parseExpression();
                ReturnStatement stmt = new ReturnStatement(eq, expr);
                block = new StatementBlock(Arrays.asList(stmt), stmt.getStartPosition(),
                                                                stmt.getEndPosition());
                fNeedsSemi = true;
            } else {
                block = parseStatementBlock();
            }

            MethodDeclarationStatement method = new MethodDeclarationStatement(
                    methodName.getStartPosition(), block.getEndPosition(), null, null, null, null,
                    null, null, methodName, null, params, block, null, null, null);
            body    = new StatementBlock(Collections.singletonList(method),
                    method.getStartPosition(), method.getEndPosition());
            lEndPos = body.getEndPosition();
        } else if (peek(Id.L_CURLY)) {
            // pretend we're parsing a class (use the property name token as the basis)
            body    = parseTypeCompositionBody(new Token(name.getStartPosition(),
                                               name.getEndPosition(), Id.CLASS));
            lEndPos = body.getEndPosition();
        }

        Token      tokAsn = match(Id.ASN);
        Expression value  = null;
        if (tokAsn != null) {
            // "=" Expression ";"
            value   = parseExpression();
            lEndPos = value.getEndPosition();
            finishValueStatement(value);
        } else if (body == null || fNeedsSemi) {
            expect(Id.SEMICOLON);
        }

        return new PropertyDeclarationStatement(lStartPos, lEndPos, exprCondition,
                modifiers, annotations, type, name, tokAsn, value, body, doc);
    }

    /**
     * Parse a block statement.
     *
     * @return a StatementBlock
     */
    StatementBlock parseStatementBlock() {
        Token tokStart = expect(Id.L_CURLY);
        List<Statement> stmts = new ArrayList<>();
        retainEmptyCursor(stmts);
        while (!atBlockEnd(false)) {
            Mark statementStart = mark();
            long lStart = peek().getStartPosition();
            try {
                stmts.add(parseStatement());
                retainEmptyCursor(stmts);
            } catch (IncompleteSyntax e) {
                // Do not reinterpret a return, assignment, condition or nested call as a
                // standalone expression. Only the intact statement prefix is supported.
                if (e.statement.getStartPosition() == lStart) {
                    stmts.add(e.statement);
                    // The cursor boundary has already consumed the intact prefix. Keep the
                    // enclosing brace and following declarations instead of scanning the open
                    // call again as an unmatched parenthesis.
                    if (f_cursor != NO_CURSOR) {
                        match(Id.SEMICOLON);
                        continue;
                    }
                }
                recoverStatement(statementStart, e);
            } catch (CompilerException e) {
                recoverStatement(statementStart, e);
            }
        }

        return new StatementBlock(stmts, tokStart.getStartPosition(), prev().getEndPosition());
    }

    /**
     * A zero-width insertion anchor after an intact statement or opening brace.
     */
    private void retainEmptyCursor(List<Statement> statements) {
        if (f_cursor != NO_CURSOR && (prev().getId() == Id.L_CURLY
                || prev().getId() == Id.R_CURLY || prev().getId() == Id.SEMICOLON)
                && endsAt(f_cursor)) {
            statements.add(cursorSite());
            match(Id.SEMICOLON);
        }
    }

    /**
     * Parse an Ecstasy statement.
     *
     * <pre>{@code
     * # note: not explicitly spelling out the grammar necessary to avoid the dangling "else" problem, but
     * #       the approach is identical to C/Java in that the parser greedily looks for an else, causing
     * #       the else to be associated with the inner-most "if" that is in the parse stack
     * # note: no "empty statement"
     * Statement
     *     TypeCompositionStatement
     *     PropertyDeclarationStatement        # note: always "static" or "private"
     *     MethodDeclarationStatement
     *     VariableDeclaration ";"
     *     Assignment ";"
     *     LabeledStatement
     *     AssertStatement
     *     BreakStatement
     *     ContinueStatement
     *     DoStatement
     *     ForStatement
     *     IfStatement
     *     ImportStatement
     *     ReturnStatement
     *     SwitchStatement
     *     TryStatement
     *     TypeDefStatement
     *     UsingStatement
     *     WhileStatement
     *     StatementBlock
     *     Expression ";"    # for parsing purposes (compilation will only allow specific expression forms)
     *
     * StatementBlock
     *     "{" Statements-opt "}"
     *
     * Statements
     *     Statement
     *     Statements Statement
     *
     * # whitespace is documented here to differentiate from the left hand side type name using ":"+access
     * LabeledStatement
     *     Name NoWhitespace ":" Whitespace Statement
     *
     * BreakStatement
     *     "break" Name-opt ";"
     *
     * ContinueStatement
     *     "continue" Name-opt ";"
     * }</pre>
     *
     * @return a statement
     */
    Statement parseStatement() {
        try (var _ = nest()) {
            return parseStatementBody();
        }
    }

    /**
     * Parse a statement, having already counted it against the nesting limit.
     *
     * @return a statement
     */
    private Statement parseStatementBody() {
        switch (peek().getId()) {
        case SEMICOLON:
            Token tokSemi = match(Id.SEMICOLON);
            log(Severity.ERROR, NO_EMPTY_STMT, tokSemi.getStartPosition(), tokSemi.getEndPosition());
            return new StatementBlock(null, tokSemi.getStartPosition(), tokSemi.getEndPosition());

        case L_CURLY:
            return parseStatementBlock();

        case ASSERT:
        case ASSERT_RND:
        case ASSERT_ARG:
        case ASSERT_BOUNDS:
        case ASSERT_TODO:
        case ASSERT_ONCE:
        case ASSERT_TEST:
        case ASSERT_DBG:
            return parseAssertStatement();

        case BREAK:
        case CONTINUE: {
            Token keyword = current();
            Token name    = match(Id.IDENTIFIER);
            Statement stmt = keyword.getId() == Id.BREAK
                    ? new BreakStatement(keyword, name)
                    : new ContinueStatement(keyword, name);

            expect(Id.SEMICOLON);
            return stmt;
        }

        case DO:
            return parseDoStatement();

        case FOR:
            return parseForStatement();

        case IF:
            return parseIfStatement();

        case IMPORT:
            return parseImportStatement(null);

        case RETURN:
            return parseReturnStatement();

        case SWITCH:
            return parseSwitchStatement();

        case TRY:
            return parseTryStatement();

        case TYPEDEF:
            return parseTypeDefStatement(null, null);

        case USING:
            return parseUsingStatement();

        case WHILE:
            return parseWhileStatement();

        case IDENTIFIER:
            Token decl;
            if (       (decl = match(Id.CLASS     )) != null
                    || (decl = match(Id.INTERFACE )) != null
                    || (decl = match(Id.SERVICE   )) != null
                    || (decl = match(Id.CONST     )) != null
                    || (decl = match(Id.ENUM      )) != null
                    || (decl = match(Id.ANNOTATION)) != null
                    || (decl = match(Id.MIXIN     )) != null) {
                putBack(decl);
                return parseTypeCompositionStatement();
            } {
            // check if it is a LabeledStatement
            Token name = expect(Id.IDENTIFIER);
            if (!name.hasTrailingWhitespace() && peek(Id.COLON) && peek().hasTrailingWhitespace()) {
                expect(Id.COLON);
                return new LabeledStatement(name, parseStatement());
            } else {
                putBack(name);
            }
        }
            // fall through
        default:
            return parseTypeCompositionComponent(null, true);
        }
    }

    /**
     * Parse an "assert" statement.
     *
     * <pre>{@code
     * AssertStatement
     *     AssertInstruction ConditionList-opt AssertMessage-opt ";"
     *
     * AssertInstruction                                 # (when active, what gets thrown)
     *     "assert"                                      # runtime, IllegalState
     *     "assert:arg"                                  # runtime, IllegalArgument
     *     "assert:bounds"                               # runtime, OutOfBounds
     *     "assert:T0D0"                                 # runtime, NotImplemented
     *     "assert:once"                                 # runtime, Assertion (only tested "the first time")
     *     "assert:rnd" NoWhitespace "(" Expression ")"  # runtime (sampling), IllegalState
     *     "assert:test"                                 # test mode (e.g. CI/QC), Assertion
     *     "assert:debug"                                # debug mode, breakpoint-only (i.e. no throw)
     *
     * AssertMessage
     *     "as" Expression
     * }</pre>
     *
     * @return an "assert" statement
     */
    Statement parseAssertStatement() {
        Token keyword = current();
        long  lEndPos = keyword.getEndPosition();

        Expression exprRate = null;
        if (keyword.getId() == Id.ASSERT_RND) {
            // for readability / clarity, whitespace after the "assert:rnd" and before the "(..)"
            // is forbidden, because the sample range "(..)" belongs to the assert, and is not
            // a condition that follows the assert
            if (keyword.hasTrailingWhitespace()) {
                long lPos = keyword.getEndPosition();
                char ch   = m_lexer.charAt(lPos);
                log(Severity.ERROR, Lexer.EXPECTED_CHAR, lPos, lPos,
                        "(", Handy.appendChar(new StringBuilder(), ch).toString());
            }

            expect(Id.L_PAREN);
            exprRate = parseExpression();
            lEndPos  = expect(Id.R_PAREN).getEndPosition();
        }

        List<AstNode> conds = null;
        if (!peek(Id.SEMICOLON) && !peek(Id.AS)) {
            conds   = parseConditionList();
            lEndPos = conds.getLast().getEndPosition();
        }

        Expression exprMsg = null;
        if (match(Id.AS) != null) {
            exprMsg = parseExpression();
            lEndPos = exprMsg.getEndPosition();
        }

        expect(Id.SEMICOLON);
        return new AssertStatement(keyword, exprRate, conds, exprMsg, lEndPos);
    }

    /**
     * Parse a "do" statement.
     *
     * <pre>{@code
     * DoStatement
     *     "do" StatementBlock "while" "(" ConditionList ","-opt ")" ";"
     * }</pre>
     *
     * @return a "do" statement
     */
    Statement parseDoStatement() {
        Token keyword = expect(Id.DO);
        StatementBlock block = parseStatementBlock();
        expect(Id.WHILE);
        expect(Id.L_PAREN);
        List<AstNode> conds = parseConditionList();
        long lEndPos = expect(Id.R_PAREN).getEndPosition();
        expect(Id.SEMICOLON);
        return new WhileStatement(keyword, conds, block, lEndPos);
    }

    /**
     * Parse a "for" statement.
     *
     * <pre>{@code
     * ForStatement
     *     "for" "(" ForCondition ")" StatementBlock
     *
     * ForCondition
     *     VariableInitializationList-opt ";" ConditionList-opt ";" VariableModificationList-opt
     *     OptionalDeclaration ":" Expression
     *     "(" OptionalDeclarations "," OptionalDeclaration ","-opt ")" ":" Expression
     *
     * # T0D0 CP trailing comma support (the parser takes none here yet)
     * VariableInitializationList
     *     VariableInitializer
     *     VariableInitializationList "," VariableInitializer
     *
     * VariableInitializer
     *     OptionalDeclaration "=" Expression
     *     "(" OptionalDeclarations "," OptionalDeclaration ","-opt ")" "=" Expression
     *
     * # T0D0 CP trailing comma support (the parser takes none here yet)
     * VariableModificationList
     *     VariableModification
     *     VariableModificationList "," VariableModification
     *
     * VariableModification
     *     Assignment
     *     Expression    # note: expression must have side-effects (i.e. not a constant)
     * }</pre>
     *
     * @return a for statement
     */
    Statement parseForStatement() {
        Token keyword = expect(Id.FOR);
        expect(Id.L_PAREN);

        // figure out which form of the "for" statement this is:
        // 1) VariableInitializationList-opt ";" Expression-opt ";" VariableModificationList-opt
        // 2) OptionalDeclarationList ":" Expression
        List<AstNode> init = new ArrayList<>();
        if (!peek(Id.SEMICOLON)) {
            boolean fFirst = true;
            do {
                AstNode LVal = peekMultiVariableInitializer();
                if (LVal == null) {
                    Token tokType = matchVarOrVal();
                    if (tokType != null) {
                        Token tokName = match(Id.IDENTIFIER);
                        if (tokName == null) {
                            // var and val are not reserved keywords; they are context sensitive types
                            putBack(tokType);
                        } else {
                            LVal = new VariableDeclarationStatement(new VariableTypeExpression(tokType), tokName, false);
                        }
                    }

                    if (LVal == null) {
                        Expression expr = parseTernaryExpression();
                        if (peek(Id.IDENTIFIER)) {
                            LVal = new VariableDeclarationStatement(expr.toTypeExpression(), expect(Id.IDENTIFIER), false);
                        } else {
                            // the expression has to be an L-Value
                            if (!expr.isLValueSyntax()) {
                                log(Severity.ERROR, NOT_ASSIGNABLE, expr.getStartPosition(), expr.getEndPosition());
                            }
                            LVal = expr;
                        }
                    }
                }

                if (fFirst && peek(Id.COLON)) {
                    AssignmentStatement cond = new AssignmentStatement(
                            LVal, expect(Id.COLON), parseExpression(), false);
                    expect(Id.R_PAREN);
                    return new ForEachStatement(keyword, cond, parseStatementBlock());
                }

                init.add(new AssignmentStatement(LVal, expect(Id.ASN), parseExpression(), false));
                fFirst = false;
            } while (match(Id.COMMA) != null);
        }

        // parse the second part
        expect(Id.SEMICOLON);
        List<AstNode> conds = (peek(Id.SEMICOLON)) ? null : parseConditionList();
        expect(Id.SEMICOLON);

        // parse the third part
        List<Statement> update = new ArrayList<>();
        while (!peek(Id.R_PAREN)) {
            if (!update.isEmpty()) {
                expect(Id.COMMA);
            }

            Expression exprUpdate = parseExpression();
            Token.Id   op         = Id.ASN;
            switch (peek().getId()) {
            case R_PAREN:
            case COMMA:
                update.add(new ExpressionStatement(exprUpdate, false));
                break;

            case ADD_ASN:
            case SUB_ASN:
            case MUL_ASN:
            case DIV_ASN:
            case MOD_ASN:
            case SHL_ASN:
            case SHR_ASN:
            case USHR_ASN:
            case BIT_AND_ASN:
            case BIT_OR_ASN:
            case BIT_XOR_ASN:
            case COND_ASN:
            case COND_AND_ASN:
            case COND_OR_ASN:
            case COND_NN_ASN:
            case COND_ELSE_ASN:
                op = peek().getId();
                // fall through
            default:
                // the expression has to be an L-Value
                if (!exprUpdate.isLValueSyntax()) {
                    log(Severity.ERROR, NOT_ASSIGNABLE,
                            exprUpdate.getStartPosition(), exprUpdate.getEndPosition());
                }
                update.add(new AssignmentStatement(exprUpdate, expect(op), parseExpression(), false));
                break;
            }
        }

        expect(Id.R_PAREN);
        return new ForStatement(keyword, (List<Statement>) (List) init, conds, update, parseStatementBlock());
    }

    /**
     * Parse an "if" statement.
     *
     * <pre>{@code
     * IfStatement
     *     "if" "(" ConditionList ","-opt ")" StatementBlock ElseStatement-opt
     *
     * ElseStatement
     *     "else" IfStatement
     *     "else" StatementBlock
     * }</pre>
     *
     * @return an "if" statement
     */
    Statement parseIfStatement() {
        Token keyword = expect(Id.IF);
        expect(Id.L_PAREN);
        List<AstNode> conds = parseConditionList();
        expect(Id.R_PAREN);
        StatementBlock block = parseStatementBlock();

        if (match(Id.ELSE) == null) {
            return new IfStatement(keyword, conds, block);
        } else {
            Statement stmtElse = peek(Id.IF) ? parseIfStatement() : parseStatementBlock();
            return new IfStatement(keyword, conds, block, stmtElse);
        }
    }

    /**
     * Parse a ConditionList, which is used in "assert", "if", "for", "while", and "do" statements.
     *
     * <pre>{@code
     * # T0D0 CP trailing comma support (the parser takes one only where "if", "do" and "while" close the list)
     * ConditionList
     *     Condition
     *     ConditionList "," Condition
     *
     * Condition
     *     ConditionalAssignmentCondition
     *     "!" "(" ConditionalAssignmentCondition ")"
     *     Expression
     *
     * ConditionalAssignmentCondition
     *     OptionalDeclaration ConditionalAssignmentOp Expression
     *     "(" OptionalDeclarations "," OptionalDeclaration ","-opt ")" ConditionalAssignmentOp Expression
     *
     * ConditionalAssignmentOp
     *     ":="
     *     "?="
     *
     * OptionalDeclarations
     *     OptionalDeclaration
     *     OptionalDeclarations "," OptionalDeclaration
     *
     * # "_" ignores a value
     * OptionalDeclaration
     *     Assignable
     *     VariableTypeExpression Name
     *     "_"
     *
     * # Assignable turns out to be just an Expression that meets certain requirements, i.e. one that ends
     * # with a Name or an ArrayIndexes
     * Assignable
     *     Name
     *     TernaryExpression "." Name
     *     TernaryExpression ArrayIndexes
     *
     * VariableTypeExpression
     *     "val"
     *     "var"
     *     TypeExpression
     * }</pre>
     *
     * @return the Expression that provides the condition, or the conditional AssignmentStatement
     */
    List<AstNode> parseConditionList() {
        List<AstNode> list = new ArrayList<>(4);
        do {
            list.add(parseCondition(false));
        } while (match(Id.COMMA) != null && !peek(Id.R_PAREN));
        return list;
    }

    AstNode parseCondition(boolean fNegated) {
        if (!fNegated && peek(Id.NOT)) {
            // test for a negated conditional assignment
            Token               tokNot  = null;
            AssignmentStatement stmtAsn = null;
            try (Attempt attempt = attempt()) {
                tokNot = expect(Id.NOT);
                if (match(Id.L_PAREN) != null) {
                    AstNode stmtPeek = parseCondition(true);
                    if (attempt.isClean() && stmtPeek instanceof AssignmentStatement) {
                        stmtAsn = (AssignmentStatement) stmtPeek;
                        attempt.keep();
                    }
                }
            } catch (CompilerException _) {}

            if (stmtAsn != null) {
                stmtAsn.negate(tokNot, expect(Id.R_PAREN));
                return stmtAsn;
            }
        }

        // it could be an OptionalDeclarationList
        AstNode LVal = peekMultiVariableInitializer();

        if (LVal == null) {
            Token tokType = matchVarOrVal();
            if (tokType != null) {
                Token tokName = match(Id.IDENTIFIER);
                if (tokName == null) {
                    // var and val are not reserved keywords; they are context sensitive types
                    putBack(tokType);
                } else {
                    LVal = new VariableDeclarationStatement(new VariableTypeExpression(tokType), tokName, false);
                }
            }

            if (LVal == null) {
                Expression expr = parseExpression();
                if (peek(Id.IDENTIFIER)) {
                    LVal = new VariableDeclarationStatement(expr.toTypeExpression(), expect(Id.IDENTIFIER), false);
                } else {
                    switch (peek().getId()) {
                    case COND_ASN:
                    case COND_NN_ASN:
                        // the expression has to be the L-Value
                        if (!expr.isLValueSyntax()) {
                            log(Severity.ERROR, NOT_ASSIGNABLE, expr.getStartPosition(), expr.getEndPosition());
                        }
                        LVal = expr;
                        break;

                    default:
                        // if we're testing for a negated conditional assignment, then an
                        // expression isn't what we're looking for, so return null; otherwise,
                        // the expression is the condition, so return it
                        return fNegated ? null : expr;
                    }
                }
            }
        }

        Token tokAsn = match(Id.COND_NN_ASN);
        if (tokAsn == null) {
            tokAsn = expect(Id.COND_ASN);
        }

        return new AssignmentStatement(LVal, tokAsn, parseExpression(), false);
    }

    /**
     * Parse an import statement.
     *
     * <pre>{@code
     * ImportStatement
     *     "import" QualifiedName ImportFinish
     *
     * ImportFinish
     *     ";"
     *     "as" Name ";"
     *     "." "*" ";"
     * }</pre>
     *
     * @return an ImportStatement
     */
    ImportStatement parseImportStatement(Expression exprCond) {
        List<Token> qualifiedName = new ArrayList<>();
        Token       simpleName    = null;
        Token       keyword       = expect(Id.IMPORT);

        // parse qualified name
        boolean first = true;
        while (first || (match(Id.DOT) != null)) {
            if (!first && match(Id.MUL) != null) {
                Token star = prev();
                expect(Id.SEMICOLON);
                return new ImportStatement(exprCond, keyword, qualifiedName, star);
            }

            simpleName = expect(Id.IDENTIFIER);
            qualifiedName.add(simpleName);
            first = false;
        }

        // optional alias override
        if (simpleName != null && match(Id.AS) != null) {
            // parse simple name
            simpleName = expect(Id.IDENTIFIER);
        }

        expect(Id.SEMICOLON);

        return new ImportStatement(exprCond, keyword, simpleName, qualifiedName);
    }

    /**
     * Parse a return statement.
     *
     * <pre>{@code
     * ReturnStatement
     *     "return" ReturnValue-opt ";"
     *
     * ReturnValue
     *     TupleLiteral
     *     ExpressionList
     * }</pre>
     *
     * @return a return statement
     */
    ReturnStatement parseReturnStatement() {
        Token keyword = expect(Id.RETURN);
        if (match(Id.SEMICOLON) != null) {
            return new ReturnStatement(keyword);
        }

        // note: it is possible that the expression list is parenthesized, in which case it will be
        //       parsed as a single expression (a tuple literal), and the compiler will have to
        //       it out later
        long start = peek().getStartPosition();
        List<Expression> exprs;
        try {
            exprs = parseExpressionList();
        } catch (IncompleteSyntax e) {
            exprs = List.of(retainPartialValue(start, e));
        }
        if (exprs.size() == 1) {
            finishValueStatement(exprs.getFirst());
        } else {
            expect(Id.SEMICOLON);
        }
        return new ReturnStatement(keyword, exprs);
    }

    /**
     * Parse a "switch" statement.
     *
     * <pre>{@code
     * SwitchStatement
     *     "switch" "(" SwitchConditionList-opt ")" "{" SwitchBlocks "}"
     *
     * SwitchBlocks
     *     SwitchBlock
     *     SwitchBlocks SwitchBlock
     *
     * # the SwitchBlockFinish is required unless the SwitchBlock does not complete (e.g. ends with a "throw")
     * SwitchBlock
     *     SwitchLabels Statements SwitchBlockFinish-opt
     *
     * SwitchLabels
     *     SwitchLabel
     *     SwitchLabels SwitchLabel
     *
     * # 1) for a SwitchStatement or SwitchExpression, each "case" expression must be a "runtime constant
     * #    expression", i.e. the compiler must be able to determine the value, or the value is known to be
     * #    a runtime constant, e.g. a property constant for a static property).
     * # 2) for a SwitchStatement or SwitchExpression, a case may specify a list of values, which is
     * #    semantically identical to having that same number of "case" labels each with one of those
     * #    values.
     * # 3) for a SwitchStatement or SwitchExpression with multiple SwitchConditions in the
     * #    SwitchConditionList or with a single SwitchCondition of a tuple type, each "case" value must be
     * #    either:
     * #    (a) a parenthesized list of expressions (a compatible tuple constant), or
     * #    (b) a constant expression of a compatible tuple type
     * # 4) each "case" expression may be any of:
     * #    (a) the type of the corresponding expression (or tuple field value) in the SwitchCondition;
     * #    (b) a Range of that type; or
     * #    (c) the wild-card "_" (compiled as the "blackhole" constant)
     * # 5) a CaseExpressionList of all wild-cards is semantically equivalent to the use of a "default"
     * #    label, and would predictably conflict with the same if both were specified.
     * SwitchLabel
     *     "case" CaseOptionList ":"
     *     "default" ":"
     *
     * SwitchBlockFinish
     *     BreakStatement
     *     ContinueStatement
     *
     * BreakStatement
     *     "break" Name-opt ";"
     *
     * ContinueStatement
     *     "continue" Name-opt ";"
     * }</pre>
     *
     * @return a switch statement
     */
    Statement parseSwitchStatement() {
        Token keyword = expect(Id.SWITCH);
        expect(Id.L_PAREN);
        List<AstNode> cond = parseSwitchCondition();
        expect(Id.R_PAREN);

        Token           tokLCurly = expect(Id.L_CURLY);
        List<Statement> stmts     = new ArrayList<>();
        boolean         fDefault  = false;
        do {
            fDefault |= parseSwitchBlock(stmts, fDefault);
        } while (match(Id.R_CURLY) == null);

        // there must be at least one case
        if (stmts.isEmpty()) {
            putBack(prev());
            expect(Id.CASE);
        }

        return new SwitchStatement(keyword, cond, new StatementBlock(stmts,
                tokLCurly.getStartPosition(), prev().getEndPosition()));
    }

    private boolean parseSwitchBlock(List<Statement> stmts, boolean fDefault) {
        boolean fAnyLabels = false;
        boolean fAnyStmts  = false;

        while (true) {
            switch (peek().getId()) {
            case CASE:
                if (fAnyStmts) {
                    return fDefault;
                }

                stmts.add(new CaseStatement(current(), parseCaseOptionList(), expect(Id.COLON)));
                fAnyLabels = true;
                break;

            case DEFAULT: {
                if (fAnyStmts) {
                    return fDefault;
                }

                Token tokDefault = current();
                if (fDefault) {
                    log(Severity.ERROR, REPEAT_DEFAULT, tokDefault.getStartPosition(), tokDefault.getEndPosition());
                }

                stmts.add(new CaseStatement(tokDefault, null, expect(Id.COLON)));
                fAnyLabels = true;
                fDefault   = true;
                break;
            }

            case BREAK:
            case CONTINUE:
            default:
                if (!fAnyLabels) {
                    log(Severity.ERROR, MISSING_CASE, peek().getStartPosition(), peek().getEndPosition());
                    if (stmts.isEmpty()) {
                        throw new CompilerException("switch must start with a case");
                    }
                }
                stmts.add(parseStatement());
                fAnyStmts = true;
                break;

            case R_CURLY:
                if (stmts.isEmpty()) {
                    log(Severity.ERROR, MISSING_CASE, peek().getStartPosition(), peek().getEndPosition());
                }
                return fDefault;
            }
        }
    }

    /**
     * Parse a "switch" condition.
     *
     * <pre>{@code
     * # T0D0 CP trailing comma support (the parser takes none here yet)
     * SwitchConditionList
     *     SwitchCondition
     *     SwitchConditionList "," SwitchCondition
     *
     * SwitchCondition
     *     VariableInitializer
     *     Expression
     *
     * VariableInitializer
     *     OptionalDeclaration "=" Expression
     *     "(" OptionalDeclarations "," OptionalDeclaration ","-opt ")" "=" Expression
     *
     * OptionalDeclarations
     *     OptionalDeclaration
     *     OptionalDeclarations "," OptionalDeclaration
     *
     * # "_" ignores a value
     * OptionalDeclaration
     *     Assignable
     *     VariableTypeExpression Name
     *     "_"
     *
     * VariableTypeExpression
     *     "val"
     *     "var"
     *     TypeExpression
     * }</pre>
     *
     * @return a switch condition, or null if there is none
     */
    private List<AstNode> parseSwitchCondition() {
        // no condition expression
        if (peek(Id.R_PAREN)) {
            return null;
        }

        List<AstNode> list = new ArrayList<>();
        do {
            list.add(parseSwitchConditionExpression());
        } while (match(Id.COMMA) != null);
        return list;
    }

    private AstNode parseSwitchConditionExpression() {
        // there's only one real left-to-right challenge here, which is an expression that begins
        // with a parenthesized expression, such as "(x+y)*2", because the opening parenthesis are
        // shared with the list form of the VariableInitializer; after parsing the first expression
        // inside the parenthesis, it will either (i) start with "var" or "val", or (ii) be followed
        // by an identifier or a comma if it is a multi VariableInitializer
        AstNode LVal = peekMultiVariableInitializer();

        // there is either a single (i.e. not the multi-form of the) VariableInitializer, or there
        // is a single expression that is the entire switch condition
        if (LVal == null) {
            Token tokType = matchVarOrVal();
            if (tokType != null) {
                Token tokName = match(Id.IDENTIFIER);
                if (tokName == null) {
                    // var and val are not reserved keywords; they are context sensitive types
                    putBack(tokType);
                } else {
                    LVal = new VariableDeclarationStatement(new VariableTypeExpression(tokType), tokName, false);
                }
            }

            if (LVal == null) {
                Expression expr = parseExpression();
                if (peek(Id.IDENTIFIER)) {
                    LVal = new VariableDeclarationStatement(expr.toTypeExpression(), expect(Id.IDENTIFIER), false);
                } else if (peek(Id.ASN)) {
                    // the expression has to be the L-Value
                    if (!expr.isLValueSyntax()) {
                        log(Severity.ERROR, NOT_ASSIGNABLE, expr.getStartPosition(), expr.getEndPosition());
                    }
                    LVal = expr;
                } else {
                    // the SwitchCondition is just an expression
                    return expr;
                }
            }
        }

        return new AssignmentStatement(LVal, expect(Id.ASN), parseExpression(), false);
    }

    /**
     * Parse an expression list for a case label, but one that does not look for a trailing ':'.
     *
     * <pre>{@code
     * # 1) for a SwitchStatement or SwitchExpression, each "case" expression must be a "runtime constant
     * #    expression", i.e. the compiler must be able to determine the value, or the value is known to be
     * #    a runtime constant, e.g. a property constant for a static property).
     * # 2) for a SwitchStatement or SwitchExpression, a case may specify a list of values, which is
     * #    semantically identical to having that same number of "case" labels each with one of those
     * #    values.
     * # 3) for a SwitchStatement or SwitchExpression with multiple SwitchConditions in the
     * #    SwitchConditionList or with a single SwitchCondition of a tuple type, each "case" value must be
     * #    either:
     * #    (a) a parenthesized list of expressions (a compatible tuple constant), or
     * #    (b) a constant expression of a compatible tuple type
     * # 4) each "case" expression may be any of:
     * #    (a) the type of the corresponding expression (or tuple field value) in the SwitchCondition;
     * #    (b) a Range of that type; or
     * #    (c) the wild-card "_" (compiled as the "blackhole" constant)
     * # 5) a CaseExpressionList of all wild-cards is semantically equivalent to the use of a "default"
     * #    label, and would predictably conflict with the same if both were specified.
     * SwitchLabel
     *     "case" CaseOptionList ":"
     *     "default" ":"
     *
     * # T0D0 CP trailing comma support (the parser takes none here yet)
     * CaseOptionList
     *     CaseOption
     *     CaseOptionList "," CaseOption
     *
     * CaseOption
     *     "(" CaseExpressionList ")"
     *     SafeCaseExpression
     *
     * # T0D0 CP trailing comma support (the parser takes none here yet)
     * CaseExpressionList
     *     CaseExpressions "," CaseExpression
     *
     * CaseExpressions
     *     CaseExpression
     *     CaseExpressions "," CaseExpression
     *
     * CaseExpression
     *     "_"
     *     Expression
     *
     * # parse for "case TernaryExpression:" because Expression parsing looks for a possible trailing ':'
     * SafeCaseExpression
     *     "_"
     *     TernaryExpression
     * }</pre>
     *
     * @return
     */
    private List<Expression> parseCaseOptionList() {
        ArrayList<Expression> listCaseOptions = new ArrayList<>();
        do {
            // check for possible tuple form: "(" CaseExpressionList "," CaseExpression ")"
            if (peek(Id.L_PAREN)) {
                Mark mark = mark();
                long lStart = expect(Id.L_PAREN).getStartPosition();

                Expression expr = peek(Id.ANY)
                        ? new IgnoredNameExpression(current())
                        : parseExpression();

                // if the expression is followed by a comma, then our guess was correct; otherwise,
                // we shouldn't be here (must back up and assume that the opening parenthesis is the
                // beginning of a single expression CaseOption)
                if (peek(Id.COMMA)) {
                    ArrayList<Expression> listTupleValues = new ArrayList<>();
                    listTupleValues.add(expr);
                    while (match(Id.COMMA) != null) {
                        listTupleValues.add(peek(Id.ANY)
                                ? new IgnoredNameExpression(current())
                                : parseExpression());
                    }
                    long lEnd = expect(Id.R_PAREN).getEndPosition();
                    listCaseOptions.add(new TupleExpression(null,  listTupleValues, lStart, lEnd));

                    // process next case option
                    continue;
                }

                // revert and assume that the case option is a single ternary expression
                restore(mark);
            }

            // single SafeCaseExpression
            listCaseOptions.add(peek(Id.ANY)
                    ? new IgnoredNameExpression(current())
                    : parseTernaryExpression());
        } while (match(Id.COMMA) != null);

        return listCaseOptions;
    }

    /**
     * Parse the multi-form of the VariableInitializer construct, or nothing.
     *
     * @return null or a MultipleLValueStatement
     */
    MultipleLValueStatement peekMultiVariableInitializer() {
        // TODO CP REVIEW this for type parsing changes
        if (!peek(Id.L_PAREN)) {
            return null;
        }

        Mark mark = mark();
        expect(Id.L_PAREN);

        List<AstNode> listLVals = new ArrayList<>();
        while (true) {
            AstNode LVal    = null;
            boolean fFirst  = listLVals.isEmpty();
            Token   tokType = matchVarOrVal();
            if (tokType != null) {
                Token tokName = matchNameOrAny();
                if (tokName == null) {
                    // var and val are not reserved keywords; they are context sensitive types
                    putBack(tokType);
                } else {
                    LVal = new VariableDeclarationStatement(new VariableTypeExpression(tokType), tokName, false);
                }
            }

            if (LVal == null) {
                // assuming that we haven't already started building a list of declarations,
                // encountering an expression followed by anything other than an identifier (for
                // a declaration) or a comma indicates that we're going down the wrong path
                // REVIEW does this correctly parse @annotated types? should "Annotations" be added to "PrimaryExpression"? (seems logical)
                Expression expr = parseExtendedExpression();

                // next token   meaning
                // ----------   ----------------------------------------
                // COMMA        the expression must be an LValue (commit)
                // IDENTIFIER   expression was the type portion of a declaration (commit)
                // R_PAREN      list is empty    : oops, it's not a multi VariableInitializer
                //              list is NOT empty: done parsing the multi VariableInitializer
                // otherwise    list is empty    : oops, it's not a multi VariableInitializer
                //              list is NOT empty: it's an error
                if (peekNameOrAny()) {
                    // there is a variable declaration to use as an L-Value
                    LVal = new VariableDeclarationStatement(expr.toTypeExpression(), expect(Id.IDENTIFIER), false);
                } else {
                    LVal = expr;
                }
            }

            // bail out if this is not a multiple value construct
            if (fFirst && !peek(Id.COMMA)) {
                restore(mark);
                return null;
            }

            // the expression has to be the L-Value
            if (!LVal.isLValueSyntax()) {
                log(Severity.ERROR, NOT_ASSIGNABLE, LVal.getStartPosition(), LVal.getEndPosition());
            } else {
                listLVals.add(LVal);
            }

            Token comma = match(Id.COMMA);
            if (!fFirst && match(Id.R_PAREN) != null) {
                return new MultipleLValueStatement(listLVals);
            }

            if (comma == null) {
                // comma is required
                expect(Id.COMMA);
            }
        }
    }

    /**
     * Parse a "try" statement.
     *
     * <pre>{@code
     * # note: a "try" without a "catch" or a "finally" must have resources, which the compiler checks
     * TryStatement
     *     "try" TryResources-opt StatementBlock TryFinish-opt
     *
     * # note: unlike "using", "try" takes no resource that is just an expression
     * TryResources
     *     "(" TryResourceList ")"
     *
     * TryFinish
     *     Catches
     *     Catches-opt "finally" StatementBlock
     *
     * Catches
     *     Catch
     *     Catches Catch
     *
     * Catch
     *     "catch" "(" TypeExpression VariableName ")" StatementBlock
     * }</pre>
     *
     * @return a "try" statement
     */
    Statement parseTryStatement() {
        Token keyword = expect(Id.TRY);
        List<AssignmentStatement> resources = null;
        if (match(Id.L_PAREN) != null) {
            resources = parseVariableInitializationList(true, false);
            expect(Id.R_PAREN);
        }

        StatementBlock block = parseStatementBlock();

        List<CatchStatement> catches = new ArrayList<>();
        while (match(Id.CATCH) != null) {
            long lStartPos = prev().getStartPosition();
            expect(Id.L_PAREN);
            VariableDeclarationStatement var = new VariableDeclarationStatement(
                    parseTypeExpression(), expectNameOrAny(), false);
            expect(Id.R_PAREN);
            catches.add(new CatchStatement(var, parseStatementBlock(), lStartPos));
        }

        StatementBlock catchall = null;
        if (match(Id.FINALLY) != null) {
            catchall = parseStatementBlock();
        }

        return new TryStatement(keyword, resources, block, catches, catchall);
    }

    /**
     * Parse a typedef statement.
     *
     * <pre>{@code
     * TypeDefStatement
     *     "typedef" ExtendedTypeExpression "as" Name ";"
     * }</pre>
     *
     * @param tokenAccess  if the typedef is a type composition component, it can be declared with
     *                     an access modifier
     *
     * @return a TypedefStatement
     */
    TypedefStatement parseTypeDefStatement(Expression exprCond, Token tokenAccess) {
        Token keyword = expect(Id.TYPEDEF);

        TypeExpression type = parseExtendedTypeExpression();

        // required "as" keyword (note: previously optional)
        expect(Id.AS);

        Token simpleName = expect(Id.IDENTIFIER);

        expect(Id.SEMICOLON);

        return new TypedefStatement(exprCond, tokenAccess == null ? keyword : tokenAccess, type, simpleName);
    }

    /**
     * Parse a "using" statement.
     *
     * <pre>{@code
     * UsingStatement
     *     "using" "(" UsingResources ")" StatementBlock
     *
     * UsingResources
     *     UsingResource
     *     UsingResources "," UsingResource
     *
     * UsingResource
     *     TryResource
     *     Expression                                          # implicitly "val _ = Expression"
     * }</pre>
     *
     * @return a "using" statement
     */
    Statement parseUsingStatement() {
        Token keyword = expect(Id.USING);
        expect(Id.L_PAREN);
        List<AssignmentStatement> resources = parseVariableInitializationList(true, true);
        expect(Id.R_PAREN);
        return new TryStatement(keyword, resources, parseStatementBlock(), null, null);
    }

    /**
     * Parse a "while" statement.
     *
     * <pre>{@code
     * WhileStatement
     *     "while" "(" ConditionList ","-opt ")" StatementBlock
     * }</pre>
     *
     * @return a "while" statement
     */
    Statement parseWhileStatement() {
        Token keyword = expect(Id.WHILE);
        expect(Id.L_PAREN);
        List<AstNode> conds = parseConditionList();
        expect(Id.R_PAREN);
        StatementBlock block = parseStatementBlock();
        return new WhileStatement(keyword, conds, block);
    }

    /**
     * Parse a variable initializer:
     *
     * <pre>{@code
     * TryResourceList
     *     TryResource
     *     TryResourceList "," TryResource
     *
     * UsingResources
     *     UsingResource
     *     UsingResources "," UsingResource
     * }</pre>
     *
     * @param fRequired   true iff at least one VariableInitializer is required
     * @param fAllowExpr  true iff a naked expression can be used as an implicit variable initializer
     *
     * @return a statement representing the variable initializer
     */
    List<AssignmentStatement> parseVariableInitializationList(boolean fRequired, boolean fAllowExpr) {
        if (!fRequired) {
            switch (peek().getId()) {
            case COMMA:
            case SEMICOLON:
            case R_PAREN:
                return null;
            }
        }

        List<AssignmentStatement> list = new ArrayList<>();
        do {
            list.add(parseVariableInitializer(fAllowExpr));
        } while (match(Id.COMMA) != null);
        return list;
    }

    /**
     * Parse a variable initializer:
     *
     * <pre>{@code
     * TryResource
     *     VariableTypeExpression VariableName ResourceAssignmentOp Expression
     *     Assignable ResourceAssignmentOp Expression
     *
     * UsingResource
     *     TryResource
     *     Expression                                          # implicitly "val _ = Expression"
     *
     * ResourceAssignmentOp
     *     "="
     *     ConditionalAssignmentOp
     * }</pre>
     *
     * @param fAllowExpr  allow an R-Value expression to be specified, as if an implicit "val _ ="
     *                    precedes it
     *
     * @return a statement representing the variable initializer
     */
    AssignmentStatement parseVariableInitializer(boolean fAllowExpr) {
        TypeExpression type = null;

        Token tokType = matchVarOrVal();
        if (tokType != null) {
            if (peekNameOrAny()) {
                type = new VariableTypeExpression(tokType);
            } else {
                // var and val are not reserved keywords; they are context sensitive types
                putBack(tokType);
            }
        }

        if (type == null) {
            Expression expr = parseExpression();
            switch (peek().getId()) {
            case ASN:
            case COND_ASN:
            case COND_NN_ASN:
                return new AssignmentStatement(expr, current(), parseExpression(), false);

            case COMMA:
            case SEMICOLON:
            case R_PAREN:
                if (fAllowExpr) {
                    long  lPos    = expr.getStartPosition();
                          type    = new VariableTypeExpression(new Token(lPos, lPos, Id.VAL));
                    Token tokName = new Token(lPos, lPos, Id.ANY);
                    Token tokAsn  = new Token(lPos, lPos, Id.ASN);
                    VariableDeclarationStatement var = new VariableDeclarationStatement(type, tokName, false);
                    return new AssignmentStatement(var, tokAsn, expr);
                }
            }

            type = expr.toTypeExpression();
        }

        VariableDeclarationStatement var = new VariableDeclarationStatement(type, expectNameOrAny(), false);

        Token tokAsn = switch (peek().getId()) {
            case ASN, COND_ASN, COND_NN_ASN -> current();
            default                         -> expect(Id.ASN);
        };

        return new AssignmentStatement(var, tokAsn, parseExpression());
    }

    /**
     * Parse a condition expression.
     *
     * <p>While parsing is of a generic Expression, there are only a few expression forms that are
     * permitted:
     * <ol>
     * <li>{@code StringLiteral "." "defined"}</li>
     * <li>{@code QualifiedName "." "present"}</li>
     * <li>{@code QualifiedName "." "versionMatches" "(" VersionLiteral ")"}</li>
     * <li>Any of 1-3 and 5 negated using {@code "!"}</li>
     * <li>Any two of 1-5 combined using {@code "&"}, {@code "&&"}, {@code "|"}, or {@code "||"}</li>
     * </ol>
     *
     * @return an expression
     */
    Expression parseLinkerCondition() {
        Expression expr = parseExpression();
        expr.validateCondition(f_errs.get());
        return expr;
    }

    /**
     * Parse a list of expressions.
     *
     * <pre>{@code
     * # T0D0 CP trailing comma support (the parser takes one only in tuple and collection literals)
     * ExpressionList
     *     Expression
     *     ExpressionList "," Expression
     * }</pre>
     *
     * @return an expression
     */
    List<Expression> parseExpressionList() {
        List<Expression> exprs = new ArrayList<>();
        do {
            exprs.add(parseExpression());
        } while (match(Id.COMMA) != null);
        return exprs;
    }

    /**
     * Parse an expression.
     *
     * @return an expression
     */
    Expression parseExpression() {
        return parseElseExpression(false);
    }

    /**
     * Parse an extended expression.
     *
     * @return an expression
     */
    Expression parseExtendedExpression() {
        return parseElseExpression(true);
    }

    /**
     * Parse an "else" expression (the "grounding" expression for any short-circuit expressions).
     *
     * <pre>{@code
     * Expression
     *     ElseExpression
     *
     * ElseExpression
     *     TernaryExpression
     *     TernaryExpression ":" ElseExpression
     * }</pre>
     *
     * @param fExtended  true to allow parsing of an extended type expression
     *
     * @return an expression
     */
    Expression parseElseExpression(boolean fExtended) {
        try (var _ = nest()) {
            Expression expr = parseTernaryExpression(fExtended);
            if (peek(Id.COLON)) {
                expr = new ElseExpression(expr, current(), parseElseExpression(false));
            }
            return expr;
        }
    }

    /**
     * Parse a ternary expression, which is the "a ? b : c" expression.
     *
     * <pre>{@code
     * # whitespace is documented here to differentiate from the conditional expression of the form "e?"
     * TernaryExpression
     *     OrExpression
     *     OrExpression Whitespace "?" TernaryExpression ":" TernaryExpression
     * }</pre>
     *
     * @return an expression
     */
    Expression parseTernaryExpression() {
        return parseTernaryExpression(false);
    }

    /**
     * Parse a ternary expression, which is the "a ? b : c" expression.
     *
     * <pre>{@code
     * # whitespace is documented here to differentiate from the conditional expression of the form "e?"
     * TernaryExpression
     *     OrExpression
     *     OrExpression Whitespace "?" TernaryExpression ":" TernaryExpression
     * }</pre>
     *
     * @param fExtended  true to allow parsing of an extended type expression
     *
     * @return an expression
     */
    Expression parseTernaryExpression(boolean fExtended) {
        Expression expr = parseOrExpression(fExtended);
        if (peek(Id.COND)) {
            expect(Id.COND);
            Expression exprThen = parseTernaryExpression(false);
            expect(Id.COLON);
            Expression exprElse = parseTernaryExpression(false);
            expr = new TernaryExpression(expr, exprThen, exprElse);
        }
        return expr;
    }

    /**
     * Parse a logical "or"/"xor" expression.
     *
     * <pre>{@code
     * OrExpression
     *     AndExpression
     *     OrExpression "||" AndExpression
     *     OrExpression "^^" AndExpression
     * }</pre>
     *
     * @param fExtended  true to allow parsing of an extended type expression
     *
     * @return an expression
     */
    Expression parseOrExpression(boolean fExtended) {
        Expression expr = parseAndExpression(fExtended);
        while (true) {
            switch (peek().getId()) {
            case COND_OR:
                expr = new CondOpExpression(expr, current(), parseAndExpression(false));
                break;

            case COND_XOR:
                expr = new RelOpExpression(expr, current(), parseAndExpression(false));
                break;

            default:
                return expr;
            }
        }
    }

    /**
     * Parse a logical "and" expression.
     *
     * <pre>{@code
     * AndExpression
     *     EqualityExpression
     *     AndExpression "&&" EqualityExpression
     * }</pre>
     *
     * @param fExtended  true to allow parsing of an extended type expression
     *
     * @return an expression
     */
    Expression parseAndExpression(boolean fExtended) {
        Expression expr = parseEqualityExpression(fExtended);
        while (peek(Id.COND_AND)) {
            expr = new CondOpExpression(expr, current(), parseEqualityExpression(false));
        }
        return expr;
    }

    /**
     * Parse an equality/inequality expression.
     *
     * <pre>{@code
     * EqualityExpression
     *     RelationalExpression
     *     EqualityExpression "==" RelationalExpression
     *     EqualityExpression "!=" RelationalExpression
     * }</pre>
     *
     * @param fExtended  true to allow parsing of an extended type expression
     *
     * @return an expression
     */
    Expression parseEqualityExpression(boolean fExtended) {
        Expression            expr     = parseRelationalExpression(fExtended);
        ArrayList<Expression> listExpr = null;
        ArrayList<Token>      listOps  = null;
        Token.Id              idPrev   = null;
        boolean               fErr     = false;
        while (peek(Id.COMP_EQ) || peek(Id.COMP_NEQ)) {
            Token      tokCmp   = current();
            Expression exprNext = parseRelationalExpression(false);
            if (idPrev == null) {
                expr = new CmpExpression(expr, tokCmp, exprNext);
            } else {
                if (listExpr == null) {
                    listExpr = new ArrayList<>();
                    listOps  = new ArrayList<>();
                    CmpExpression exprPrev = (CmpExpression) expr;
                    listExpr.add(exprPrev.getExpression1());
                    listOps .add(exprPrev.getOperator());
                    listExpr.add(exprPrev.getExpression2());
                    expr = null;
                }

                listOps.add(tokCmp);
                listExpr.add(exprNext);

                Token.Id idCur = tokCmp.getId();
                if (idPrev != null && idCur != idPrev && !fErr) {
                    log(Severity.ERROR, BAD_CHAINED_EQ,
                            tokCmp.getStartPosition(), tokCmp.getEndPosition());
                    fErr = true;
                }
            }

            idPrev = tokCmp.getId();
        }

        return expr == null
                ? new CmpChainExpression(listExpr, listOps.toArray(new Token[0]))
                : expr;
    }

    /**
     * Parse a relational expression.
     *
     * <pre>{@code
     * RelationalExpression
     *     AssignmentExpression
     *     AssignmentExpression "<=>" AssignmentExpression
     *     RelationalExpression "<"   AssignmentExpression
     *     RelationalExpression "<="  AssignmentExpression
     *     RelationalExpression ">"   AssignmentExpression
     *     RelationalExpression ">="  AssignmentExpression
     * }</pre>
     *
     * @param fExtended  true to allow parsing of an extended type expression
     *
     * @return an expression
     */
    Expression parseRelationalExpression(boolean fExtended) {
        Expression expr = parseAssignmentExpression(fExtended);
        Unchained: switch (peek().getId()) {
        case COMP_LT:
        case COMP_LTEQ:
        case COMP_GT:
        case COMP_GTEQ:
            expr = new CmpExpression(expr, current(), parseAssignmentExpression(false));
            switch (peek().getId()) {
            case COMP_LT:
            case COMP_LTEQ:
            case COMP_GT:
            case COMP_GTEQ:
                // it's a chained comparison
                break Unchained;
            }
            return expr;

        case COMP_ORD:
            return new CmpExpression(expr, current(), parseAssignmentExpression(false));

        default:
            return expr;
        }

        ArrayList<Expression> listExpr = new ArrayList<>();
        ArrayList<Token>      listOps  = new ArrayList<>();
        CmpExpression exprPrev = (CmpExpression) expr;
        listExpr.add(exprPrev.getExpression1());
        listOps .add(exprPrev.getOperator());
        listExpr.add(exprPrev.getExpression2());
        boolean fFirstAscending = exprPrev.isAscending();

        boolean fErr = false;
        while (true) {
            boolean fThisAscending;
            switch (peek().getId()) {
            case COMP_LT:
            case COMP_LTEQ:
                fThisAscending = true;
                break;

            case COMP_GT:
            case COMP_GTEQ:
                fThisAscending = false;
                break;

            default:
                return new CmpChainExpression(listExpr, listOps.toArray(new Token[0]));
            }

            listOps .add(current());
            listExpr.add(parseAssignmentExpression(false));

            if (fThisAscending != fFirstAscending && !fErr) {
                log(Severity.ERROR, BAD_CHAINED_CMP,
                        expr.getStartPosition(), expr.getEndPosition());
                fErr = true;
            }
        }
    }

    /**
     * Parse an assignment expression.
     *
     * <pre>{@code
     * AssignmentExpression
     *     RangeExpression
     *     RangeExpression "<-" AssignmentExpression
     * }</pre>
     *
     * @param fExtended  true to allow parsing of an extended type expression
     *
     * @return an expression
     */
    Expression parseAssignmentExpression(boolean fExtended) {
        Expression expr = parseRangeExpression(fExtended);
        if (peek(Id.ASN_EXPR)) {
            Expression exprLValue = expr;
            Token      tokAsnExpr = expect(Id.ASN_EXPR);
            Expression exprRValue = parseAssignmentExpression(false);    // i.e. right-to-left

            // for now, syntactic sugar
            //
            //   {
            //   val tmp=rvalue;
            //   lvalue=tmp;
            //   return tmp;
            //   }
            //
            // TODO eventually replace this with a proper expression
            //
            Token                        tokVal    = new Token(tokAsnExpr.getStartPosition(), tokAsnExpr.getEndPosition(), Id.VAL);
            Token                        tokTmp    = new Token(tokAsnExpr.getStartPosition(), tokAsnExpr.getEndPosition(), Id.IDENTIFIER, "#tmp");
            Token                        tokAsn    = new Token(tokAsnExpr.getStartPosition(), tokAsnExpr.getEndPosition(), Id.ASN);
            VariableTypeExpression       typeDecl  = new VariableTypeExpression(tokVal);
            VariableDeclarationStatement stmtDecl  = new VariableDeclarationStatement(typeDecl, tokTmp, false);
            AssignmentStatement          stmtTmp   = new AssignmentStatement(stmtDecl, tokAsn, exprRValue);
            AssignmentStatement          stmtAsn   = new AssignmentStatement(exprLValue, tokAsn, new NameExpression(tokTmp));
            Token                        tokRet    = new Token(exprLValue.getStartPosition(), exprLValue.getStartPosition(), Id.RETURN);
            ReturnStatement              stmtRet   = new ReturnStatement(tokRet, new NameExpression(tokTmp));
            StatementBlock               stmtBlock = new StatementBlock(List.of(stmtTmp, stmtAsn, stmtRet), exprLValue.getStartPosition(), exprRValue.getEndPosition());
            expr = new StatementExpression(stmtBlock);
        }
        return expr;
    }

    /**
     * Parse an interval or range expression.
     *
     * <pre>{@code
     * RangeExpression
     *     BitwiseExpression
     *     RangeExpression ".."   BitwiseExpression
     *     RangeExpression ">.."  BitwiseExpression
     *     RangeExpression "..<"  BitwiseExpression
     *     RangeExpression ">..<" BitwiseExpression
     * }</pre>
     *
     * @param fExtended  true to allow parsing of an extended type expression
     *
     * @return an expression
     */
    Expression parseRangeExpression(boolean fExtended) {
        Expression expr = parseBitwiseExpression(fExtended);
        while (true) {
            switch (peek().getId()) {
            case I_RANGE_I:
            case E_RANGE_I:
            case I_RANGE_E:
            case E_RANGE_E:
                expr = new RelOpExpression(expr, current(), parseBitwiseExpression(fExtended));
                break;

            default:
                return expr;
            }
        }
    }

    /**
     * Parse a bitwise shift expression.
     *
     * <pre>{@code
     * BitwiseExpression
     *     AdditiveExpression
     *     BitwiseExpression "<<"  AdditiveExpression
     *     BitwiseExpression ">>"  AdditiveExpression
     *     BitwiseExpression ">>>" AdditiveExpression
     *     BitwiseExpression "&"   AdditiveExpression
     *     BitwiseExpression "^"   AdditiveExpression
     *     BitwiseExpression "|"   AdditiveExpression
     * }</pre>
     *
     * @param fExtended  true to allow parsing of an extended type expression
     *
     * @return an expression
     */
    Expression parseBitwiseExpression(boolean fExtended) {
        Expression expr = parseAdditiveExpression(fExtended);
// TODO CP is any special type handling necessary for BIT_OR (`|`) if expr came back as a type
        while (true) {
            switch (peek().getId()) {
            case SHL:
            case SHR:
            case USHR:
            case BIT_AND:
            case BIT_XOR:
            case BIT_OR:
                expr = new RelOpExpression(expr, current(), parseAdditiveExpression(fExtended));
                break;

            default:
                return expr;
            }
        }
    }

    /**
     * Parse an addition or subtraction expression.
     *
     * <pre>{@code
     * AdditiveExpression
     *     MultiplicativeExpression
     *     AdditiveExpression "+" MultiplicativeExpression
     *     AdditiveExpression "-" MultiplicativeExpression
     * }</pre>
     *
     * @param fExtended  true to allow parsing of an extended type expression
     *
     * @return an expression
     */
    Expression parseAdditiveExpression(boolean fExtended) {
// TODO CP type handling? (if expr comes back as a type)
        Expression expr = parseMultiplicativeExpression(fExtended);
        while (peek(Id.ADD) || peek(Id.SUB)) {
            expr = new RelOpExpression(expr, current(), parseMultiplicativeExpression(fExtended));
        }
        return expr;
    }

    /**
     * Parse a multiplication / division / modulo expression.
     *
     * <pre>{@code
     * MultiplicativeExpression
     *     ElvisExpression
     *     MultiplicativeExpression "*"  ElvisExpression
     *     MultiplicativeExpression "/"  ElvisExpression
     *     MultiplicativeExpression "%"  ElvisExpression
     *     MultiplicativeExpression "/%" ElvisExpression
     * }</pre>
     *
     * @param fExtended  true to allow parsing of an extended type expression
     *
     * @return an expression
     */
    Expression parseMultiplicativeExpression(boolean fExtended) {
        Expression expr = parseElvisExpression(fExtended);
        while (true) {
            switch (peek().getId()) {
            case MUL:
            case DIV:
            case MOD:
            case DIVREM:
                expr = new RelOpExpression(expr, current(), parseElvisExpression(false));
                break;

            default:
                return expr;
            }
        }
    }

    /**
     * Parse an "elvis" expression, which is of the form "a ?: b".
     *
     * <pre>{@code
     * ElvisExpression
     *     PrefixExpression
     *     PrefixExpression "?:" ElvisExpression
     * }</pre>
     *
     * @param fExtended  true to allow parsing of an extended type expression
     *
     * @return an expression
     */
    Expression parseElvisExpression(boolean fExtended) {
        Expression expr = parsePrefixExpression(fExtended);
        if (peek(Id.COND_ELSE)) {
            expr = new ElvisExpression(expr, current(), parseElvisExpression(false));
        }
        return expr;
    }

    /**
     * Parse a prefix expression.
     *
     * <pre>{@code
     * PrefixExpression
     *     PostfixExpression
     *     "++" PrefixExpression
     *     "--" PrefixExpression
     *     "+" PrefixExpression
     *     "-" PrefixExpression
     *     "!" PrefixExpression
     *     "~" PrefixExpression
     * }</pre>
     *
     * @param fExtended  true to allow parsing of an extended type expression
     *
     * @return an expression
     */
    Expression parsePrefixExpression(boolean fExtended) {
        try (var _ = nest()) {
            return parsePrefixExpressionBody(fExtended);
        }
    }

    /**
     * Parse a prefix expression, having already counted it against the nesting limit. A chain of
     * unary operators recurses here directly, without passing back through the expression chain,
     * so it needs its own count.
     *
     * @param fExtended  true to allow parsing of an extended type expression
     *
     * @return an expression
     */
    private Expression parsePrefixExpressionBody(boolean fExtended) {
        switch (peek().getId()) {
        case ADD:
            return new UnaryPlusExpression(current(), parsePrefixExpression(false));

        case SUB:
            return new UnaryMinusExpression(current(), parsePrefixExpression(false));

        case NOT:
        case BIT_NOT:
            return new UnaryComplementExpression(current(), parsePrefixExpression(false));

        case INC:
        case DEC:
            return new SequentialAssignExpression(current(), parsePrefixExpression(false));

        default:
            return parsePostfixExpression(fExtended);
        }
    }

    /**
     * Parse a prefix expression.
     *
     * <pre>{@code
     * # see comment on primary expression to understand why type parameter list needs to be parsed as part
     * # of name
     * PostfixExpression
     *     PrimaryExpression
     *     PostfixExpression "++"
     *     PostfixExpression "--"
     *     PostfixExpression ArgumentList
     *     PostfixExpression AsyncArgumentList
     *     PostfixExpression ArrayDims             # T0D0 REVIEW - is this correct? (does it imply that the expression is a type expression?)
     *     PostfixExpression ArrayIndexes
     *     PostfixExpression NoWhitespace "?"
     *     PostfixExpression "." "&"-opt DotNameFinish
     *     PostfixExpression "." "&" "new"
     *     PostfixExpression "." "new" NewFinish
     *     PostfixExpression "." "as" "(" ExtendedTypeExpression ")"
     *     PostfixExpression "." "is" "(" ExtendedTypeExpression ")"
     *
     * AsyncArgumentList
     *     "^(" ")"
     *     "^(" Arguments ","-opt ")"
     *
     * ArrayDims
     *     "[" DimIndicators-opt "]"
     *
     * # T0D0 CP trailing comma support (the parser takes none here yet)
     * DimIndicators
     *     DimIndicator
     *     DimIndicators "," DimIndicator
     *
     * DimIndicator
     *     "?"
     *
     * ArrayIndexes
     *     "[" ExpressionList "]"
     *
     * # T0D0 CP trailing comma support (the parser takes one only in tuple and collection literals)
     * ExpressionList
     *     Expression
     *     ExpressionList "," Expression
     *
     * DotNameFinish
     *     Name TypeParameterTypeList-opt
     *     "default"
     *
     * # the arguments are optional only after an array type, as in "new String[]"; the sizes of an array
     * # follow its type, as in "new Int[size](i -> 0)", and are not part of the TypeExpression
     * NewFinish
     *     TypeExpression NewArguments-opt AnonClassBody-opt
     *     ArgumentList
     *
     * NewArguments
     *     ArrayIndexes ArgumentList-opt
     *     ArgumentList
     * }</pre>
     *
     * @param fExtended  true to allow parsing of an extended type expression
     *
     * @return an expression
     */
    Expression parsePostfixExpression(boolean fExtended) {
        try {
            return parsePostfixValue(fExtended);
        } catch (IncompleteSyntax e) {
            if (f_cursor == NO_CURSOR) {
                throw e;
            }
            return new IncompleteExpression(e.statement);
        }
    }

    /**
     * Retain a cursor hole as syntax so enclosing operators establish their real contexts.
     */
    private Expression parsePostfixValue(boolean fExtended) {
        Expression expr = parsePrimaryExpression(fExtended);
        while (true) {
            switch (peek().getId()) {
            case COND:
                if (peek().hasLeadingWhitespace()) {
                    // the trailing "?" operator MUST NOT have whitespace before it, otherwise
                    // it indicates a ternary operator
                    return expr;
                }
// TODO CP possible handling for type?
                expr = new NotNullExpression(expr, current());
                break;

// TODO CP case NOT: (non-auto-narrow type)

            case INC:
            case DEC:
                expr = new SequentialAssignExpression(expr, current());
                break;

            case DOT: {
                Token dot = expect(Id.DOT);
                if (endsAt(f_cursor)) {
                    throw incomplete(expr, dot, List.of(), List.of());
                }
                switch (peek().getId()) {
                case NEW: {
                    expr = parseNewExpression(expr);
                    break;
                }

                case AS:
                case IS: {
                    Token          keyword  = current();
                    Token          tokOpen  = expect(Id.L_PAREN);
                    TypeExpression exprType = parseExtendedTypeExpression();
                    Token          tokClose = expect(Id.R_PAREN);
                    expr = keyword.getId() == Id.AS
                            ? new AsExpression(expr, keyword, exprType, tokClose)
                            : new IsExpression(expr, keyword, exprType, tokClose);
                    break;
                }

                case BIT_AND:
                case DEFAULT:
                case IDENTIFIER: {
                    Token noDeRef = match(Id.BIT_AND);
                    Token name    = match(Id.DEFAULT);
                    if (name == null) {
                        name = match(Id.NEW);
                        if (name == null) {
                            name = expect(Id.IDENTIFIER);
                        }
                    }
                    // a cursor at the name's start, right after the dot, completes the member too,
                    // with nothing of it typed
                    if (noDeRef == null && name.getId() == Id.IDENTIFIER
                            && name.getStartPosition() <= f_cursor && f_cursor <= name.getEndPosition()
                            && endsAt(name.getEndPosition(), true)) {
                        var hole = incomplete(expr, dot, name);
                        if (peek(Id.L_PAREN) || peek(Id.ASYNC_PAREN)) {
                            expr = new IncompleteExpression(hole.statement);
                            break;
                        }
                        throw hole;
                    }
                    long                 lEndPos = name.getEndPosition();
                    List<TypeExpression> params  = null;

                    Token tokPeekLT = match(Id.COMP_LT);
                    if (tokPeekLT != null) {
                        putBack(tokPeekLT);
                        try (Attempt attempt = attempt()) {
                            params = parseTypeParameterTypeList(true, true);
                            if (attempt.isClean()) {
                                attempt.keep();
                                lEndPos = prev().getEndPosition();
                            } else {
                                params = null;
                            }
                        } catch (CompilerException _) {}
                    }

                    if (expr instanceof NamedTypeExpression) {
                        expr = new NamedTypeExpression((NamedTypeExpression) expr,
                                Collections.singletonList(name), params, lEndPos);
                    } else {
                        expr = new NameExpression(expr, noDeRef, name, params, lEndPos);
                    }
                    break;
                }

                default:
                    // unexpected token, so pretend we were looking for a name
                    expect(Id.IDENTIFIER);
                    skipToNextStatement();
                    return expr;
                }
                break;
            }

            case L_PAREN:
            case ASYNC_PAREN:
                // ArgumentList
                expr = parseInvocation(expr);
                break;

            case L_SQUARE: {
                // ArrayDims
                // ArrayIndex
                expect(Id.L_SQUARE);
                if (match(Id.R_SQUARE) != null) {
                    // "SomeClass[]"
                    TypeExpression type = new ArrayTypeExpression(expr.toTypeExpression(), 0,
                            prev().getEndPosition());
                    Token tokNext = peek();
                    if (tokNext.getId() == Id.COLON && !tokNext.hasLeadingWhitespace()) {
                        expect(Id.COLON);
                        expr = parseComplexLiteral(type);
                    } else {
                        expr = type;
                    }
                } else if (match(Id.COND) == null) {
                    // "someArray[3]"
                    List<Expression> indexes = parseExpressionList();
                    expr = new ArrayAccessExpression(expr, indexes,
                            expectPartialClose(Id.R_SQUARE, indexes));
                } else {
                    // "SomeClass[?,?]"
                    int cExplicitDims = 1;
                    while (match(Id.R_SQUARE) == null) {
                        expect(Id.COMMA);
                        expect(Id.COND);
                        ++cExplicitDims;
                    }
                    TypeExpression type = new ArrayTypeExpression(expr.toTypeExpression(),
                            cExplicitDims, prev().getEndPosition());
                    Token tokNext = peek();
                    if (tokNext.getId() == Id.COLON && !tokNext.hasLeadingWhitespace()) {
                        expect(Id.COLON);
                        expr = parseComplexLiteral(type);
                    } else {
                        expr = type;
                    }
                }
                break;
            }

            default:
                return expr;
            }
        }
    }

    NewExpression parseNewExpression(Expression left) {
        Token            keyword = expect(Id.NEW);
        TypeExpression   type    = null;
        List<Expression> args    = null;
        int              dims    = -1;
        StatementBlock   body    = null;
        long             lEndPos = 0;

        if (peek(Id.L_PAREN)) {
            // this could be a type expression inside parenthesis, or it could be an
            // argument list for a "virtual new"; assume it's a virtual new, and we'll back
            // up if we were wrong
            Mark mark = mark();
            args    = f_partialAnalysis
                    ? parsePartialArguments(new NewExpression(left, keyword, null, List.of(),
                            -1, null, keyword.getEndPosition()), false)
                    : parseArgumentList(true, false, false);
            lEndPos = prev().getEndPosition();

            Token.Id idNext = peek().getId();
            if (args.size() == 1 && (idNext == Id.L_PAREN || idNext == Id.L_SQUARE)) {
                // this wasn't supposed to be an argument list, it was supposed to be a type
                restore(mark);
                args = null;
            }
        }

        if (args == null) {
            type    = parseTypeExpression();
            lEndPos = type.getEndPosition();

            // we always need arguments, but if the arguments are an empty array indicator,
            // e.g. "new Int[]", then we've already eaten the arguments when we parsed the type
            // expression
            boolean fArray = type instanceof ArrayTypeExpression;
            if (fArray) {
                if (peek(Id.L_SQUARE)) {
                    try {
                        args = f_partialAnalysis
                                ? parsePartialArguments(new NewExpression(left, keyword, type, List.of(),
                                        ((ArrayTypeExpression) type).getDimensions(), null, lEndPos), false)
                                : parseArgumentList(true, false, true);
                    } catch (IncompleteSyntax failure) {
                        // Finish the construction's suffix so a written supplier does not hide
                        // the dimension cursor. This prefix query does not validate the supplier.
                        if (prev().getId() == Id.R_SQUARE) {
                            parseArgumentList(false, false, false);
                        }
                        throw failure;
                    }
                    dims    = args.size();
                    lEndPos = prev().getEndPosition();
                } else {
                    args = Collections.emptyList();
                }

                // parenthesized arguments after the dims
                List<Expression> argsTrailing = f_partialAnalysis && peek(Id.L_PAREN)
                        ? parsePartialArguments(new NewExpression(left, keyword, type, args,
                                dims, null, lEndPos), false)
                        : parseArgumentList(false, false, false);
                if (argsTrailing != null) {
                    if (!argsTrailing.isEmpty()) {
                        if (args.isEmpty()) {
                            args = argsTrailing;
                        } else {
                            args.addAll(argsTrailing);
                        }
                    }
                    lEndPos = prev().getEndPosition();
                }
            } else {
                try {
                    args = f_partialAnalysis
                            ? parsePartialArguments(new NewExpression(left, keyword, type, List.of(),
                                    -1, null, type.getEndPosition()), false)
                            : parseArgumentList(true, false, false);
                } catch (IncompleteSyntax failure) {
                    if (left == null && peek(Id.L_CURLY)) {
                        // Preserve the anonymous body as construction syntax. A cursor probe
                        // must not mistake it for ordinary construction followed by a block.
                        body = parseTypeCompositionBody(keyword);
                        var site = failure.statement;
                        site.replaceChild(site.getTarget(), new NewExpression(left, keyword, type,
                                List.of(), -1, body, prev().getEndPosition()));
                    }
                    throw failure;
                }
                lEndPos = prev().getEndPosition();
            }

            if (left == null && peek(Id.L_CURLY)) {
                body    = parseTypeCompositionBody(keyword);
                lEndPos = prev().getEndPosition();
            }
        }

        return new NewExpression(left, keyword, type, args, dims, body, lEndPos);
    }

    /**
     * Parse a primary expression.
     *
     * <ul><li>
     * Note: A parenthesized Expression, a TupleLiteral, and a LambdaExpression share a parse path
     * </li><li>
     * Note: The use of QualifiedName instead of a simple Name here (which would be logical and even
     *       expected since PostfixExpression takes care of the ".Name.Name" etc. suffix parsing) is
     *       used to capture the case where the expression is a type expression containing type
     *       parameters, and which the opening {@code <} of the type parameters would be parsed by
     *       the RelationalExpression rule if we miss handling it here. Unfortunately, that means
     *       that the TypeParameterList is parsed speculatively if the {@code <} opening token is
     *       encountered after a name, because it could (might/will occasionally) still be a
     *       "less than sign" and not a parameterized type.
     * </li></ul>
     *
     * <pre>{@code
     * # Note: A parenthesized Expression, a TupleLiteral, and a LambdaExpression share a parse path
     * # Note: The use of QualifiedName instead of a simple Name here (which would be logical and even
     * #       expected since PostfixExpression takes care of the ".Name.Name" etc. suffix parsing) is
     * #       used to capture the case where the expression is a type expression containing type
     * #       parameters, and which the opening '<' of the type parameters would be parsed by the
     * #       RelationalExpression rule if we miss handling it here. Unfortunately, that means that the
     * #       TypeParameterList is parsed speculatively if the '<' opening token is encountered after
     * #       a name, because it could (might/will occasionally) still be a "less than sign" and not a
     * #       parametized type.
     * # Note: An expression that starts with "function", "immutable" or an annotation is a type.
     * PrimaryExpression
     *     "(" ExtendedExpression ")"
     *     "new" NewFinish
     *     "&"-opt "construct"-opt QualifiedName NoAutoNarrowModifier-opt TypeParameterTypeList-opt
     *     StatementExpression
     *     SwitchExpression
     *     LambdaExpression
     *     "_"
     *     Literal
     *     FunctionTypeExpression
     *     "immutable" PrefixTypeExpression
     *     Annotation PrefixTypeExpression
     *
     * # in parentheses, the parser also reads the types that only an ExtendedTypeExpression allows, such
     * # as "(private Node)"
     * ExtendedExpression
     *     Expression
     *     ExtendedTypeExpression
     *
     * # a "block expression" is a lambda with an implicit "()->" preamble and with an implicit "()"
     * # trailing invocation, i.e. it is a block of statements that executes, and at the end, it must
     * # return a value (unlike a "naked" lambda, it can not just be an expression)
     * StatementExpression
     *     StatementBlock                              # a "block expression"
     *     "throw" TernaryExpression                   # non-completing
     *     "T0D0" TodoFinish-opt                       # non-completing
     *     AlwaysAssertInstruction AssertMessage-opt   # non-completing
     *
     * AlwaysAssertInstruction
     *     "assert"                                    # runtime, IllegalState
     *     "assert:arg"                                # runtime, IllegalArgument
     *     "assert:bounds"                             # runtime, OutOfBounds
     *     "assert:T0D0"                               # runtime, NotImplemented
     * }</pre>
     *
     * @param fExtended  true to allow parsing of an extended type expression
     *
     * @return an expression
     */
    Expression parsePrimaryExpression(boolean fExtended) {
        if (f_cursor != NO_CURSOR && endsAt(f_cursor)) {
            return new IncompleteExpression(cursorSite());
        }
        switch (peek().getId()) {
        case ANY: {
            IgnoredNameExpression exprIgnore = new IgnoredNameExpression(current());
            return peek(Id.LAMBDA)
                    ? new LambdaExpression(Collections.singletonList(exprIgnore),
                        expect(Id.LAMBDA), parseLambdaBody(), exprIgnore.getStartPosition())
                    : exprIgnore;
        }

        case NEW:
            return parseNewExpression(null);

        case THROW:
            return new ThrowExpression(expect(Id.THROW), parseTernaryExpression(), null);

        case ASSERT:
        case ASSERT_ARG:
        case ASSERT_BOUNDS:
        case ASSERT_TODO: {
            Token keyword = current();
            Expression expr = null;
            switch (peek().getId()) {
            case AS:
            case SEMICOLON:
            case COMMA:
            case COND:
            case COLON:
            case R_PAREN:
            case R_SQUARE:
            case R_CURLY:
                break;

            default:
                expr = parseTernaryExpression();
                break;
            }

            Expression exprMsg = null;
            if (match(Id.AS) != null) {
                exprMsg = parseTernaryExpression();
            }

            if (expr != null) {
                log(Severity.ERROR, ASSERT_EXPR_COND, expr.getStartPosition(), expr.getEndPosition());
            }
            return new ThrowExpression(keyword, expr, exprMsg);
        }

        case ASSERT_RND:
        case ASSERT_ONCE:
        case ASSERT_TEST:
        case ASSERT_DBG: {
            // these are not guaranteed to be non-completing; assume "assert" was intended
            expect(Id.ASSERT);                  // this will always throw an exception
            throw new IllegalStateException();  // ... so it should not reach this line
        }

        case TODO:
            return parseTodoExpression();

        case FUNCTION:
        case IMMUTABLE:
        case AT:
            return fExtended
                ? parseExtendedTypeExpression()
                : parseTypeExpression();

        case PUBLIC:
        case PROTECTED:
        case PRIVATE:
            if (fExtended) {
                return parseExtendedTypeExpression();
            }
            // fall through
        default:
        case BIT_AND:
        case CONSTRUCT:
        case IDENTIFIER: {
            if (fExtended) {
                Token decl;
                if (       (decl = match(Id.CONST  )) != null
                        || (decl = match(Id.ENUM   )) != null
                        || (decl = match(Id.MODULE )) != null
                        || (decl = match(Id.PACKAGE)) != null
                        || (decl = match(Id.SERVICE)) != null
                        || (decl = match(Id.CLASS  )) != null
                        || (decl = match(Id.STRUCT )) != null) {
                    putBack(decl);
                    return parseExtendedTypeExpression();
                }
            }

            // the preamble can contain a leading "&" and a leading "construct". the "construct"
            // ends up getting relocated from the left most position where it is parsed, to the
            // right-most position in the name itself, e.g. "construct A.B.C" becomes a name
            // expression of "A.B.C.construct". even more complex, it is possible to obtain a
            // reference to the constructor itself using the notation "&construct A.B.C", which
            // means that the no-de-reference indicator also gets moved to the right with the
            // "construct"
            Token   amp       = match(Id.BIT_AND);
            Token   construct = match(Id.CONSTRUCT);
            Token   name      = expect(Id.IDENTIFIER);
            boolean fNormal   = amp == null && construct == null;

            // test for single-param implicit lambda
            if (fNormal && peek(Id.LAMBDA)) {
                return new LambdaExpression(Collections.singletonList(new NameExpression(name)),
                        expect(Id.LAMBDA), parseLambdaBody(), name.getStartPosition());
            }

            // the no-de-ref goes with the construct if there is a construct, not with the name
            Token nameNDR      = construct == null ? amp : null;
            Token constructNDR = construct != null ? amp : null;

            // parse qualified name (which is necessary because we may have to tack on a
            // "construct" to the end)
            long           lEndPos = prev().getEndPosition();
            NameExpression left    = null;
            boolean        fQuit   = false;
            Token          dot;
            while (nameNDR == null && (dot = match(Id.DOT)) != null) {
                if (fNormal && atLineEnd(f_cursor)) {
                    // the name on the next line starts the next statement, not this access
                    throw incomplete(new NameExpression(left, nameNDR, name, null, lEndPos), dot, List.of(), List.of());
                }
                Token nameNext = match(Id.IDENTIFIER);
                if (nameNext == null) {
                    // it's not a ".name" construct, so the name expression ended BEFORE the dot
                    putBack(dot);
                    fQuit = true;
                    break;
                }

                left = new NameExpression(left, nameNDR, name, null, lEndPos);
                if (fNormal && nameNext.getStartPosition() <= f_cursor && f_cursor <= nameNext.getEndPosition()
                        && endsAt(nameNext.getEndPosition(), true)) {
                    var hole = incomplete(left, dot, nameNext);
                    if (peek(Id.L_PAREN) || peek(Id.ASYNC_PAREN)) {
                        return new IncompleteExpression(hole.statement);
                    }
                    throw hole;
                }
                nameNDR = null;                     // only gets applied once
                name    = nameNext;
                lEndPos = name.getEndPosition();
            }

            if (fQuit || !fNormal) {
                // have to build the expression for the trailing name
                NameExpression expr = new NameExpression(left, nameNDR, name,
                        parseTypeParameterTypeList(false, true), lEndPos);

                // construct is added to the end of the list if it was specified
                if (construct != null) {
                    expr = new NameExpression(expr, constructNDR, construct, null, lEndPos);
                }

                return expr;
            }

            if (left == null && name.getStartPosition() < f_cursor && f_cursor <= name.getEndPosition()
                    && endsAt(name.getEndPosition())) {
                logIncomplete();
                throw new IncompleteSyntax(new IncompleteStatement(name, f_cursor, INCOMPLETE_EXPRESSION));
            }

            // test for a non-auto-narrowing modifier ("!")
            Token tokNoNarrow = !peek().hasLeadingWhitespace()
                    ? match(Id.NOT)
                    : null;

            // test to see if there is a type parameter list (implying the expression is a type,
            // or a name of a method specifying "redundant return types"
            List<TypeExpression> params = null;
            Token tokPeekLT = match(Id.COMP_LT);
            if (tokPeekLT != null) {
                putBack(tokPeekLT);
                try (Attempt attempt = attempt()) {
                    params = parseTypeParameterTypeList(true, true);
                    if (attempt.isClean()
                            // "index<size>>1" is a comparison and a shift, not a type
                            && (peek().getId() != Id.COMP_GT || peek().hasLeadingWhitespace())) {
                        attempt.keep();
                        lEndPos = prev().getEndPosition();
                    } else {
                        params = null;
                    }
                } catch (CompilerException _) {}
            }

            // test to see if this is a tuple literal of the form "Tuple:(", or some other
            // type literal of the form "type:["
            if (peek(Id.COLON)) {
                Token colon = expect(Id.COLON);
                if (!colon.hasLeadingWhitespace()) {
                    switch (peek().getId()) {
                    case L_PAREN:
                        if (left != null || !"Tuple".equals(name.getValueText())) {
                            break;
                        }
                        // fall through
                    case L_SQUARE:
                    case DIV:
                    case DIR_CUR:
                    case DIR_PARENT:
                        return parseComplexLiteral(new NamedTypeExpression(null,
                                toList(left, name), null, tokNoNarrow, params, lEndPos));
                    }
                }

                putBack(colon);
            }

            // note to future self: the reason that we have NameExpression with <params>
            // (which seems almost self-evident to ALWAYS be a type and not a name) is because
            // we have the ability to do this: "Int32 i = lit.to<Int32>();" (redundant return)
            return tokNoNarrow == null
                    ? new NameExpression(left, null, name, params, lEndPos)
                    : new NamedTypeExpression(null, toList(left, name), null, tokNoNarrow, params, lEndPos);
        }

        case L_PAREN: {
            // this could be a tuple literal, a tuple assignee of a `<-` expression, a simple
            // parenthesized expression, a parenthesized type expression, or a lambda
            // expression's parameter list
            //
            // to differentiate, we need to look forward, for example to see:
            // * are the parenthesis empty?
            // * within the parenthesis, are the contents comma-delimited or comma-trailed?
            // * after the closing parenthesis, is there a lambda operator "->"?
            // * after the closing parenthesis, is there an expression assignment operator "<-"?
            // * are there any explicit type indicators used, such as "private" or "struct"
            //   followed by an identifier?
            //
            // determine which one of these needs to be parsed:
            // normal expression
            // type expression
            // tuple expression
            // name or other lvalue list (known to be followed by `->` or `<-`)
            // type+name list (known to be followed by `->`)
            Token tokLParen = expect(Id.L_PAREN);
            // TODO CP shouldn't this be:
            // (match(Id.R_PAREN, match(Id.COMMA) == null) != null) {
            if (match(Id.R_PAREN, match(Id.COMMA) != null) != null) {
                Token lambdaOp = match(Id.LAMBDA);
                if (lambdaOp != null) {
                    // zero-argument lambda
                    return new LambdaExpression(Collections.emptyList(), lambdaOp,
                            parseLambdaBody(), tokLParen.getStartPosition());
                } else {
                    // the empty tuple: "()" (or the empty tuple with a trailing comma: "(,)")
                    return new TupleExpression(null, null, tokLParen.getStartPosition(), prev().getEndPosition());
                }
            }

            Expression expr = parseExtendedExpression();
            switch (peek().getId()) {
            case COMMA:
                // expression list indicates tuple literal or lambda expression
                // inferred-type parameter list; the remainder of the list needs to be
                // parsed to see if it's followed by a lambda operator
                List<Expression> exprs = new ArrayList<>();
                exprs.add(expr);
                Token tupleClose;
                while ((tupleClose = match(Id.COMMA) == null
                        ? expectPartialClose(Id.R_PAREN, exprs)
                        : matchPartialClose(Id.R_PAREN, exprs)) == null) {
                    exprs.add(parseExpression());
                }

                if (peek(Id.LAMBDA)) {
                    return new LambdaExpression(exprs, expect(Id.LAMBDA),
                            parseLambdaBody(), tokLParen.getStartPosition());
                }

                // it's a Tuple literal
                return new TupleExpression(null, exprs, tokLParen.getStartPosition(), tupleClose.getEndPosition());

            case R_PAREN:
                // this is either a parenthesized expression or a single parameter for a
                // lambda (it's not a tuple literal)
                expect(Id.R_PAREN);
                if (peek(Id.LAMBDA)) {
                    return new LambdaExpression(Collections.singletonList(expr),
                            expect(Id.LAMBDA), parseLambdaBody(), tokLParen.getStartPosition());
                } else {
                    // just a parenthesized expression
                    return new ParenthesizedExpression(expr,
                            tokLParen.getStartPosition(), prev().getEndPosition());
                }

            case IDENTIFIER:
            case ANY: {
                // it has to be a lambda, because we just parsed an expression (which must
                // have been a parameter type) and now we have the parameter name
                List<Parameter> params = new ArrayList<>();
                params.add(new Parameter(expr.toTypeExpression(), expectNameOrAny()));
                while (match(Id.R_PAREN, match(Id.COMMA) == null) == null) {
                    TypeExpression type = parseTypeExpression();
                    Token          name = expectNameOrAny();
                    params.add(new Parameter(type, name));
                }

                return new LambdaExpression(params, expect(Id.LAMBDA),
                        parseLambdaBody(), tokLParen.getStartPosition());
            }

            default:
                return new ParenthesizedExpression(expr, tokLParen.getStartPosition(),
                        expectPartialClose(Id.R_PAREN, List.of(expr)).getEndPosition());
            }
        }

        case L_CURLY:
            return new StatementExpression(parseStatementBlock());

        case SWITCH:
            return parseSwitchExpression();

        case L_SQUARE:
            return parseComplexLiteral(null);

        case LIT_BIT:
        case LIT_NIBBLE:
        case LIT_CHAR:
        case LIT_STRING:
        case LIT_BINSTR:
        case LIT_INT:
        case LIT_INT8:
        case LIT_INT16:
        case LIT_INT32:
        case LIT_INT64:
        case LIT_INT128:
        case LIT_INTN:
        case LIT_UINT8:
        case LIT_UINT16:
        case LIT_UINT32:
        case LIT_UINT64:
        case LIT_UINT128:
        case LIT_UINTN:
        case LIT_DEC:
        case LIT_DECA:
        case LIT_DEC32:
        case LIT_DEC64:
        case LIT_DEC128:
        case LIT_DECN:
        case LIT_FLOAT:
        case LIT_FLOAT8E4:
        case LIT_FLOAT8E5:
        case LIT_BFLOAT16:
        case LIT_FLOAT16:
        case LIT_FLOAT32:
        case LIT_FLOAT64:
        case LIT_FLOAT128:
        case LIT_FLOATN:
        case LIT_DATE:
        case LIT_TIMEOFDAY:
        case LIT_TIME:
        case LIT_TIMEZONE:
        case LIT_DURATION:
        case LIT_VERSION:
            return new LiteralExpression(current());

        case TEMPLATE: {
            Token            token    = current();
            long             lStart   = token.getStartPosition();
            long             lEnd     = token.getEndPosition();
            Object[]         aoParts  = (Object[]) token.getValue();
            int              cParts   = aoParts.length;
            List<Expression> listExpr = new ArrayList<>(cParts);
            for (Object oPart : aoParts) {
                if (oPart instanceof Token[] aToken) {
                    Parser parser = new Parser(this, aToken);
                    listExpr.add(parser.parseExpression());
                    if (!parser.eof()) {
                        Token tokNext = parser.next();
                        log(Severity.ERROR, TEMPLATE_EXTRA, lStart, lEnd, tokNext.getValueText());
                    }
                } else {
                    listExpr.add(new LiteralExpression((Token) oPart));
                }
            }
            return new TemplateExpression(listExpr, lStart, lEnd);
        }

        case BIN_FILE:
        case STR_FILE:
        case DIV:
        case DIR_CUR:
        case DIR_PARENT: {
            Token   tokStart  = peek();
            long    lStart    = tokStart.getStartPosition();
            boolean fBin      = tokStart.getId() == Id.BIN_FILE;
            boolean fStr      = tokStart.getId() == Id.STR_FILE;
            boolean fContents = fBin | fStr;
            if (fContents) {
                assert !tokStart.hasTrailingWhitespace();
                next();
            }

            Token   tokFile  = parsePath();
            String  sFile    = (String) tokFile.getValue();
            boolean fDir     = !fContents && sFile.endsWith("/");
            long    lEnd     = tokFile.getEndPosition();
            Object  resource = m_source.resolvePath(sFile);

            Token   tokData = null;
            boolean fErr    = false;
            if (fContents || resource != null) {
                if (fBin) {
                    byte[] abData = null;
                    try {
                        abData = m_source.includeBinary(sFile);
                    } catch (IOException _) {}
                    if (abData == null) {
                        abData = new byte[0];
                        fErr   = true;
                    }
                    tokData = new Token(lStart, lEnd, Id.LIT_BINSTR, abData);
                } else if (fStr) {
                    String sData = null;
                    try {
                        Source source = m_source.includeString(sFile);
                        sData = source == null ? null : source.toRawString();
                    } catch (IOException _) {}
                    if (sData == null) {
                        sData = "";
                        fErr  = true;
                    }
                    tokData = new Token(lStart, lEnd, Id.LIT_STRING, sData);
                }
            } else {
                return new LiteralExpression(tokFile);
            }

            if (fErr) {
                log(Severity.ERROR, INVALID_PATH, lStart, lEnd, sFile);
                throw new CompilerException("no such directory or file: " + sFile);
            }

            return fContents
                    ? new LiteralExpression(tokData)
                    : new FileExpression(null, tokFile, resource);
        }
        }
    }

    private static List<Token> toList(NameExpression left, Token name) {
        if (left == null) {
            return Collections.singletonList(name);
        }

        List<Token> names = left.getNameTokens();
        names.add(name);
        return names;
    }

    /**
     * Starting with the current token, eat all tokens that are part of a potential file or
     * directory name, and return that file name as a "literal path" token.
     *
     * @return  the file or directory name as a literal path token
     */
    Token parsePath() {
        StringBuilder sb     = new StringBuilder();
        Token         tokDiv = current();
        long          lPos   = tokDiv.getStartPosition();
        while (true) {
            sb.append(tokDiv.getId().TEXT);

            // whitespace after the divider indicates the end of the path
            if (tokDiv.hasTrailingWhitespace()) {
                return new Token(lPos, tokDiv.getEndPosition(), Id.LIT_PATH, sb.toString());
            }

            // DIV          -> DIR_CUR | DIR_PARENT | DOT | IDENTIFIER
            // DIR_CUR      -> DIR_CUR | DIR_PARENT | DOT | IDENTIFIER
            // DIR_PARENT   -> DIR_CUR | DIR_PARENT | DOT | IDENTIFIER
            // IDENTIFIER   -> DOT | DIV
            // DOT          -> IDENTIFIER
            // note: there are no keywords in a path, so they're all treated as identifiers
            switch (peek().getId()) {
            case DOT:
                Token tokDot = current();
                sb.append('.');
                if (tokDot.hasTrailingWhitespace()) {
                    log(Severity.ERROR, INVALID_PATH, lPos, tokDot.getEndPosition(), sb.toString());
                    throw new CompilerException("illegal include-file path: " + sb);
                }
                // fall through
            case ALLOW:
            case ANNOTATION:  case AS:         case ASSERT:    case AVOID:
            case BREAK:       case CASE:       case CATCH:     case CLASS:
            case CONDITIONAL: case CONST:      case CONSTRUCT: case CONTINUE:
            case DEFAULT:     case DELEGATES:  case DESIRED:   case DO:
            case ELSE:        case EMBEDDED:   case ENUM:      case EXTENDS:
            case FINALLY:     case FOR:        case FUNCTION:  case IF:
            case IMMUTABLE:   case IMPLEMENTS: case IMPORT:    case INCORPORATES:
            case INJECT:      case INTERFACE:  case INTO:      case IS:
            case MIXIN:       case MODULE:     case NEW:       case OPTIONAL:
            case OUTER:       case PACKAGE:    case PREFER:    case PRIVATE:
            case PROTECTED:   case PUBLIC:     case REQUIRED:  case RETURN:
            case SERVICE:     case STATIC:     case STRUCT:    case SUPER:
            case SWITCH:      case THIS:       case THROW:     // no T0D0
            case TRY:         case TYPEDEF:    case USING:     case VAL:
            case VAR:         case VOID:       case WHILE:     case IDENTIFIER:
                untilDiv: while (true) {
                    Token tokName;
                    switch (peek().getId()) {
                    case ALLOW:
                    case ANNOTATION:  case AS:         case ASSERT:    case AVOID:
                    case BREAK:       case CASE:       case CATCH:     case CLASS:
                    case CONDITIONAL: case CONST:      case CONSTRUCT: case CONTINUE:
                    case DEFAULT:     case DELEGATES:  case DESIRED:   case DO:
                    case ELSE:        case EMBEDDED:   case ENUM:      case EXTENDS:
                    case FINALLY:     case FOR:        case FUNCTION:  case IF:
                    case IMMUTABLE:   case IMPLEMENTS: case IMPORT:    case INCORPORATES:
                    case INJECT:      case INTERFACE:  case INTO:      case IS:
                    case MIXIN:       case MODULE:     case NEW:       case OPTIONAL:
                    case OUTER:       case PACKAGE:    case PREFER:    case PRIVATE:
                    case PROTECTED:   case PUBLIC:     case REQUIRED:  case RETURN:
                    case SERVICE:     case STATIC:     case STRUCT:    case SUPER:
                    case SWITCH:      case THIS:       case THROW:     // no T0D0
                    case TRY:         case TYPEDEF:    case USING:     case VAL:
                    case VAR:         case VOID:       case WHILE:     case IDENTIFIER:
                        tokName = current();
                        break;

                    default:
                        tokName = expect(Id.IDENTIFIER);
                        break;
                    }

                    sb.append(tokName.getValue());
                    if (tokName.hasTrailingWhitespace()) {
                        return new Token(lPos, tokName.getEndPosition(), Id.LIT_PATH, sb.toString());
                    }

                    Token.Id id;
                    switch (id = peek().getId()) {
                    case DOT:
                    case SUB:
                        tokDot = current();
                        sb.append(id.TEXT);
                        if (tokDot.hasTrailingWhitespace()) {
                            log(Severity.ERROR, INVALID_PATH, lPos, tokDot.getEndPosition(), sb.toString());
                            throw new CompilerException("illegal include-file path: " + sb);
                        }
                        break;

                    case DIV:
                        tokDiv = current();
                        break untilDiv;

                    default:
                        return new Token(lPos, tokName.getEndPosition(), Id.LIT_PATH, sb.toString());
                    }
                }
                break;

            case DIR_CUR:
            case DIR_PARENT:
                tokDiv = current();
                break;

            default:
                return new Token(lPos, tokDiv.getEndPosition(), Id.LIT_PATH, sb.toString());
            }
        }
    }

    /**
     * Parse a Lambda body and turn it into a StatementBlock if necessary.
     *
     * @return a StatementBlock representing the body of the lambda
     */
    StatementBlock parseLambdaBody() {
        Token firstToken = peek();
        if (firstToken.getId() == Id.L_CURLY) {
            return parseStatementBlock();
        }

        Token fakeReturn = new Token(firstToken.getStartPosition(), firstToken.getStartPosition(), Id.RETURN);
        ReturnStatement stmt = new ReturnStatement(fakeReturn, parseExpression());
        return new StatementBlock(Collections.singletonList(stmt), stmt.getStartPosition(), stmt.getEndPosition());
    }

    /**
     * Parse a "to-do" expression.
     *
     * <pre>{@code
     * StatementExpression
     *     ...
     *     "T0D0" TodoFinish-opt                       # non-completing
     *     ...
     *
     * # the line form ends the statement: the parser acts as if a ";" followed it
     * TodoFinish
     *     InputCharacter-not-"(" InputCharacters LineTerminator
     *     NoWhitespace "(" Expression-opt ")"
     * }</pre>
     *
     * @return a ThrowExpression for a T0D0
     */
    ThrowExpression parseTodoExpression() {
        Expression message  = null;
        Token      keyword  = expect(Id.TODO);
        Token      endToken = null;
        if (keyword.getValue() == null) {
            if (match(Id.L_PAREN) != null) {
                endToken = match(Id.R_PAREN);
                if (endToken == null) {
                    message = parseExpression();
                    endToken = expect(Id.R_PAREN);
                }
            }
        } else {
            // the text is held in the String value of the "T0D0" keyword's token
            message = new LiteralExpression(keyword);

            // unfortunately, we have to pretend that the "end of line" T0D0 is followed by a
            // semicolon
            putBack(new Token(keyword.getEndPosition(), keyword.getEndPosition(), Id.SEMICOLON));
        }

        return new ThrowExpression(keyword, null, message, endToken);
    }

    /**
     * Parses a "switch" expression.
     *
     * <pre>{@code
     * SwitchExpression
     *     "switch" "(" SwitchConditionList-opt ")" "{" SwitchExpressionBlocks "}"
     *
     * SwitchExpressionBlocks
     *     SwitchExpressionBlock
     *     SwitchExpressionBlocks SwitchExpressionBlock
     *
     * SwitchExpressionBlock
     *     SwitchLabels Expression ";"
     *
     * SwitchLabels
     *     SwitchLabel
     *     SwitchLabels SwitchLabel
     *
     * # 1) for a SwitchStatement or SwitchExpression, each "case" expression must be a "runtime constant
     * #    expression", i.e. the compiler must be able to determine the value, or the value is known to be
     * #    a runtime constant, e.g. a property constant for a static property).
     * # 2) for a SwitchStatement or SwitchExpression, a case may specify a list of values, which is
     * #    semantically identical to having that same number of "case" labels each with one of those
     * #    values.
     * # 3) for a SwitchStatement or SwitchExpression with multiple SwitchConditions in the
     * #    SwitchConditionList or with a single SwitchCondition of a tuple type, each "case" value must be
     * #    either:
     * #    (a) a parenthesized list of expressions (a compatible tuple constant), or
     * #    (b) a constant expression of a compatible tuple type
     * # 4) each "case" expression may be any of:
     * #    (a) the type of the corresponding expression (or tuple field value) in the SwitchCondition;
     * #    (b) a Range of that type; or
     * #    (c) the wild-card "_" (compiled as the "blackhole" constant)
     * # 5) a CaseExpressionList of all wild-cards is semantically equivalent to the use of a "default"
     * #    label, and would predictably conflict with the same if both were specified.
     * SwitchLabel
     *     "case" CaseOptionList ":"
     *     "default" ":"
     * }</pre>
     *
     * @return a SwitchExpression
     */
    SwitchExpression parseSwitchExpression() {
        Token keyword = expect(Id.SWITCH);
        expect(Id.L_PAREN);
        List<AstNode> cond = parseSwitchCondition();
        expect(Id.R_PAREN);

        List<AstNode> contents  = new ArrayList<>();
        boolean       fDefault  = false;
        boolean       fNeedExpr = false;
        expect(Id.L_CURLY);
        while (true) {
            switch (peek().getId()) {
            case CASE:
                contents.add(new CaseStatement(current(), parseCaseOptionList(), expect(Id.COLON)));
                fNeedExpr = true;
                break;

            case DEFAULT: {
                Token tokDefault = current();
                if (fDefault) {
                    log(Severity.ERROR, REPEAT_DEFAULT,
                            tokDefault.getStartPosition(), tokDefault.getEndPosition());
                }
                contents.add(new CaseStatement(tokDefault, null, expect(Id.COLON)));
                fDefault  = true;
                fNeedExpr = true;
            }
                break;

            default:
                if (!fNeedExpr) {
                    log(Severity.ERROR, MISSING_CASE, peek().getStartPosition(), peek().getEndPosition());
                    throw new CompilerException("switch must start with a case");
                }

                contents.add(parseExpression()); // TODO it's an ExpressionList, so while match(',') ...
                expect(Id.SEMICOLON);
                fNeedExpr = false;
                break;

            case R_CURLY:
                if (contents.isEmpty()) {
                    // there must be at least one case
                    // this should result in the appropriate error being logged
                    expect(Id.CASE);
                } else if (fNeedExpr) {
                    // the last thing in "contents" is a CaseStatement; missing the expression!
                    // this should result in the appropriate error being logged
                    contents.add(parseExpression());
                }

                return new SwitchExpression(keyword, cond, contents, expect(Id.R_CURLY).getEndPosition());
            }
        }
    }

    /**
     * Parse a complex literal.
     *
     * <pre>{@code
     * # a single expression in parentheses is a tuple only if a comma follows it
     * TupleLiteral
     *     "(" ","-opt ")"                                             # the empty Tuple
     *     "(" Expression "," ")"
     *     "(" Expression "," ExpressionList ","-opt ")"               # implicit type is Tuple
     *     "Tuple" TypeParameterTypeList-opt NoWhitespace ":" "(" ExpressionList-opt ")"
     *
     * # the type of a typed collection literal must be Collection, Set, List, or Array
     * CollectionLiteral
     *     "[" CollectionContents-opt "]"                                  # compile/runtime type is Array
     *     TypeExpression NoWhitespace ":" "[" CollectionContents-opt "]"
     *
     * CollectionContents
     *     ExpressionList ","-opt
     *
     * MapLiteral
     *     "[" EntryList "]"                                           # compile/runtime type is Map
     *     TypeExpression NoWhitespace ":" "[" EntryList-opt "]"       # type must be Map
     *
     * EntryList
     *     Entries ","-opt
     *
     * Entries
     *     Entry
     *     Entries "," Entry
     *
     * Entry
     *     Expression "=" Expression
     *
     * # whitespace may follow the ":" of a typed path, file, directory or file store literal
     * PathLiteral
     *     "Path" NoWhitespace ":" Dir NoWhitespace PathName-opt
     *
     * FileLiteral
     *     "File" NoWhitespace ":" File
     *     ...
     *
     * DirectoryLiteral
     *     "Directory" NoWhitespace ":" Dir
     *     ...
     *
     * FileStoreLiteral
     *     "FileStore" NoWhitespace ":" Dir NoWhitespace PathName-opt
     * }</pre>
     *
     * @return a literal expression
     */
    Expression parseComplexLiteral(TypeExpression type) {
        String sType;
        if (type == null) {
            sType = "";
        } else if (type instanceof ArrayTypeExpression) {
            sType = "Array";
        } else {
            sType = type.toString();
            int of = sType.indexOf('<');
            if (of >= 0) {
                sType = sType.substring(0, of);
            }
        }

        switch (sType) {
        case "":
            // this could be an array, or a range, or a map
            // (fall through)
        case "Collection":
        case "Set":
        case "List":
        case "Array": {
            Token tokOpen   = expect(Id.L_SQUARE);
            long  lStartPos = type == null ? tokOpen.getStartPosition() : type.getStartPosition();

            List<Expression> exprs = new ArrayList<>();
            while (match(Id.R_SQUARE) == null) {
                Expression expr = parseExpression();
                exprs.add(expr);
                if (match(Id.COMMA) == null) {
                    if (sType.isEmpty() && exprs.size() == 1) {
                        // special handling for a map
                        if (peek().getId() == Id.ASN) {
                            List<Expression> keys   = new ArrayList<>();
                            List<Expression> values = new ArrayList<>();
                            Token close;
                            while ((close = match(Id.R_SQUARE)) == null) {
                                keys.add(keys.isEmpty() ? expr : parseExpression());
                                expect(Id.ASN);
                                values.add(parseExpression());
                                if (match(Id.COMMA) == null) {
                                    close = expectPartialClose(Id.R_SQUARE, values);
                                    break;
                                }
                            }

                            long           ofMap    = tokOpen.getStartPosition();
                            Token          tokName  = new Token(ofMap, ofMap, Id.IDENTIFIER, "Map");
                            TypeExpression exprType = new NamedTypeExpression(null,
                                    Collections.singletonList(tokName), null, null, null, ofMap);
                            return new MapExpression(exprType, keys, values, close.getEndPosition());
                        }
                    }

                    return new ListExpression(type, exprs, lStartPos,
                            expectPartialClose(Id.R_SQUARE, exprs).getEndPosition());
                }
            }
            return new ListExpression(type, exprs, lStartPos, prev().getEndPosition());
        }

        case "Range":
        case "Interval": {
            // parseRangeExpression() logic
            Expression expr1     = parseBitwiseExpression(false);
            Token      tokDotDot = switch (peek().getId()) {
                case E_RANGE_I,
                     I_RANGE_E,
                     E_RANGE_E -> current();
                default        -> expect(Id.I_RANGE_I);
            };
            Expression expr2     = parseBitwiseExpression(false);
            return new RelOpExpression(expr1, tokDotDot, expr2);
        }

        case "Map": {
            expect(Id.L_SQUARE);
            List<Expression> keys   = new ArrayList<>();
            List<Expression> values = new ArrayList<>();
            while (match(Id.R_SQUARE) == null) {
                keys.add(parseExpression());
                expect(Id.ASN);
                values.add(parseExpression());
                if (match(Id.COMMA) == null) {
                    return new MapExpression(type, keys, values,
                            expectPartialClose(Id.R_SQUARE, values).getEndPosition());
                }
            }
            return new MapExpression(type, keys, values, prev().getEndPosition());
        }

        case "Tuple": {
            expect(Id.L_PAREN);
            var exprs = new ArrayList<Expression>();
            Token close;
            while ((close = matchPartialClose(Id.R_PAREN, exprs)) == null) {
                if (!exprs.isEmpty()) {
                    expect(Id.COMMA);
                }
                exprs.add(parseExpression());
            }
            return new TupleExpression(type, exprs, type.getStartPosition(),
                    close.getEndPosition());
        }

        case "Path":
            return new LiteralExpression(parsePath());

        case "File":
        case "Directory":
        case "FileStore": {
            Token   tokFile  = parsePath();
            String  sFile    = (String) tokFile.getValue();
            boolean fReqFile = "File".equals(sType);
            boolean fReqDir  = sFile.endsWith("/") || !fReqFile;
            long    lStart   = type.getStartPosition();
            long    lEnd     = tokFile.getEndPosition();
            Object  resource = m_source.resolvePath(sFile);

            if (resource == null                                        // path must exist
                    || fReqFile && fReqDir                              // can't be both
                    || fReqDir  && !(resource instanceof ResourceDir)   // dir is expected
                    || fReqFile && !(resource instanceof File)) {       // file is expected
                log(Severity.ERROR, INVALID_PATH, lStart, lEnd, sFile);
                if (resource == null) {
                    throw new CompilerException("no such file: " + sFile);
                }
            }
            return new FileExpression(type, tokFile, resource);
        }

        default: {
            Expression expr = parseExpression();
            log(Severity.ERROR, BAD_CUSTOM, expr.getStartPosition(), expr.getEndPosition(), type, expr);
            return expr;
        }
        }
    }

    /**
     * Parse a type expression.
     *
     * <pre>{@code
     * TypeExpression
     *     IntersectingTypeExpression
     * }</pre>
     *
     * @return a TypeExpression
     */
    public TypeExpression parseTypeExpression() {
        return parseIntersectingTypeExpression(false);
    }

    /**
     * Parse an extended type expression.
     *
     * <pre>{@code
     * # the extended form also allows the types that name a kind of class or a view of an object, e.g.
     * # "const", "struct Point" or "private Node"
     * ExtendedTypeExpression
     *     ExtendedIntersectingTypeExpression
     * }</pre>
     *
     * @return a TypeExpression
     */
    public TypeExpression parseExtendedTypeExpression() {
        return parseIntersectingTypeExpression(true);
    }

    /**
     * Parse a type expression of the form "Type + Type" or "Type - Type".
     *
     * <pre>{@code
     * # '+' creates an intersection of two types; '-' creates a difference of two types
     * IntersectingTypeExpression
     *     UnionedTypeExpression
     *     IntersectingTypeExpression "+" UnionedTypeExpression
     *     IntersectingTypeExpression "-" UnionedTypeExpression
     *
     * ExtendedIntersectingTypeExpression
     *     ExtendedUnionedTypeExpression
     *     ExtendedIntersectingTypeExpression "+" ExtendedUnionedTypeExpression
     *     ExtendedIntersectingTypeExpression "-" ExtendedUnionedTypeExpression
     * }</pre>
     *
     * @param fExtended  true to parse for the "extended" form instead of the "limited" form
     *
     * @return a type expression
     */
    TypeExpression parseIntersectingTypeExpression(boolean fExtended) {
        return parseIntersectingTypeExpression(fExtended, false);
    }

    /**
     * Pass header recovery explicitly through the type grammar; other type contexts stay strict.
     */
    private TypeExpression parseIntersectingTypeExpression(boolean fExtended, boolean fHeader) {
        TypeExpression expr = parseUnionedTypeExpression(fExtended, fHeader);
        Token tokOp;
        do {
            if ((tokOp = match(Id.ADD)) != null || (tokOp = match(Id.SUB)) != null) {
                expr = new BiTypeExpression(expr, tokOp, parseUnionedTypeExpression(fExtended, fHeader));
            }
        } while (tokOp != null);
        return expr;
    }

    /**
     * Parse a type expression of the form "Type | Type", otherwise .
     *
     * <pre>{@code
     * UnionedTypeExpression
     *     PrefixTypeExpression
     *     UnionedTypeExpression "|" PrefixTypeExpression
     *
     * ExtendedUnionedTypeExpression
     *     ExtendedPrefixTypeExpression
     *     ExtendedUnionedTypeExpression "|" ExtendedPrefixTypeExpression
     * }</pre>
     *
     * @param fExtended  true to parse for the "extended" form instead of the "limited" form
     *
     * @return a type expression
     */
    TypeExpression parseUnionedTypeExpression(boolean fExtended, boolean fHeader) {
        TypeExpression expr = parseNonBiTypeExpression(fExtended, fHeader);
        while (peek(Id.BIT_OR)) {
            expr = new BiTypeExpression(expr, expect(Id.BIT_OR), parseNonBiTypeExpression(fExtended, fHeader));
        }
        return expr;
    }

    /**
     * Parse any type expression that does NOT look like "Type + Type" or "Type | Type".
     *
     * <pre>{@code
     * PrefixTypeExpression
     *     PostfixTypeExpression
     *     "immutable" PrefixTypeExpression
     *     Annotation PrefixTypeExpression
     *
     * # a lone "immutable" is followed by one of "as", ")", ">", ",", "|", "+" or "-"
     * ExtendedPrefixTypeExpression
     *     ExtendedPostfixTypeExpression
     *     "immutable" ExtendedPrefixTypeExpression
     *     Annotation ExtendedPrefixTypeExpression
     *     "immutable"
     *     "const"
     *     "enum"
     *     "module"
     *     "package"
     *     "service"
     *     "class"
     *
     * # the sizes of an array, as in "Int[5]", are not part of the type; see NewFinish
     * PostfixTypeExpression
     *     PrimaryTypeExpression
     *     PostfixTypeExpression NoWhitespace "?"
     *     PostfixTypeExpression ArrayDims
     *
     * ExtendedPostfixTypeExpression
     *     ExtendedPrimaryTypeExpression
     *     ExtendedPostfixTypeExpression NoWhitespace "?"
     *     ExtendedPostfixTypeExpression ArrayDims
     *
     * PrimaryTypeExpression
     *     "(" ExtendedTypeExpression ")"
     *     NamedTypeExpression
     *     FunctionTypeExpression
     *     "_"
     *
     * ExtendedPrimaryTypeExpression
     *     PrimaryTypeExpression
     *     TypeAccessModifier NamedTypeExpression
     *
     * TypeAccessModifier
     *     "struct"
     *     AccessModifier
     *
     * ArrayDims
     *     "[" DimIndicators-opt "]"
     *
     * # T0D0 CP trailing comma support (the parser takes none here yet)
     * DimIndicators
     *     DimIndicator
     *     DimIndicators "," DimIndicator
     *
     * DimIndicator
     *     "?"
     * }</pre>
     *
     * @param fExtended  true to parse for the "extended" form instead of the "limited" form
     *
     * @return a type expression
     */
    TypeExpression parseNonBiTypeExpression(boolean fExtended, boolean fHeader) {
        try (var _ = nest()) {
            return parseNonBiTypeExpressionBody(fExtended, fHeader);
        }
    }

    /**
     * Parse a type expression, having already counted it against the nesting limit.
     *
     * @param fExtended  true to allow parsing of an extended type expression
     *
     * @return a type expression
     */
    private TypeExpression parseNonBiTypeExpressionBody(boolean fExtended, boolean fHeader) {
        retainEmptyTypeArgument(fHeader);
        TypeExpression type;
        Token tokAccess = null;
        switch (peek().getId()) {
        case L_PAREN:
            expect(Id.L_PAREN);
            type = parseIntersectingTypeExpression(true, fHeader);
            expectHeaderTypeClose(Id.R_PAREN, List.of(type), fHeader);
            break;

        case AT:
            type = parseAnnotatedTypeExpression(fExtended, fHeader);
            break;

        case FUNCTION:
            type = parseFunctionTypeExpression(fHeader);
            break;

        case IMMUTABLE: {
            Token tokImmut = current();

            // the trailing type is optional in the "extended" form of the type syntax
            if (fExtended) {
                switch (peek().getId()) {
                case AS:
                case R_PAREN:
                case COMP_GT:
                case COMMA:
                case BIT_OR:
                case ADD:
                case SUB:
                    return new KeywordTypeExpression(tokImmut);
                }
            }

            type = new DecoratedTypeExpression(tokImmut, parseNonBiTypeExpression(fExtended, fHeader));
            break;
        }

        case ANY:
            return new KeywordTypeExpression(current());

        case PUBLIC:
        case PROTECTED:
        case PRIVATE:
            tokAccess = current();
            if (!fExtended) {
                log(Severity.ERROR, EXT_TYPE_SYNTAX, tokAccess.getStartPosition(),
                        tokAccess.getEndPosition(), tokAccess.getValueText());
            }
            // fall through
        default:
            if (fExtended && tokAccess == null) {
                Token tokKeyword;
                if (       (tokKeyword = match(Id.CONST  )) != null
                        || (tokKeyword = match(Id.ENUM   )) != null
                        || (tokKeyword = match(Id.MODULE )) != null
                        || (tokKeyword = match(Id.PACKAGE)) != null
                        || (tokKeyword = match(Id.SERVICE)) != null
                        || (tokKeyword = match(Id.CLASS  )) != null) {
                    return new KeywordTypeExpression(tokKeyword);
                }
                tokAccess = match(Id.STRUCT);
            }
            type = parseNamedTypeExpression(tokAccess, fHeader);
            break;
        }

        while (true) {
            switch (peek().getId()) {
            case L_SQUARE: {
                // Sizes belong to the surrounding construction, not to its type. Look ahead
                // with a branch so a cursor hole is reported only when the sizes are reparsed
                // with their owning NewExpression. No diagnostic escapes a discarded lookahead.
                Mark mark = mark();
                var branch = f_errs.get().branch(null);
                try (var _ = reportingTo(branch)) {
                    expect(Id.L_SQUARE);
                    int cDims    = 0;
                    int cIndexes = 0;
                    while (true) {
                        if (f_cursor != NO_CURSOR && canRetainIncomplete()) {
                            int dimensions = cDims + cIndexes + 1 + (peek(Id.COMMA) ? 1 : 0);
                            restore(mark);
                            return new ArrayTypeExpression(type, dimensions, f_cursor);
                        }
                        if (match(Id.R_SQUARE) != null) {
                            break;
                        }
                        if (cDims + cIndexes > 0) {
                            expect(Id.COMMA);
                        }

                        Token dim = peek();
                        if (match(Id.COND) == null) {
                            Expression index = f_partialAnalysis ? parsePartialValue() : parseExpression();
                            ++cIndexes;
                            if (f_cursor != NO_CURSOR && (containsCursorHole(index) || canRetainIncomplete())) {
                                int dimensions = cDims + cIndexes + (peek(Id.COMMA) ? 1 : 0);
                                long end = Math.max(f_cursor, prev().getEndPosition());
                                restore(mark);
                                return new ArrayTypeExpression(type, dimensions, end);
                            }
                            if (cIndexes == 1 && cDims > 0) {
                                log(Severity.ERROR, ALL_OR_NO_DIMS, dim.getStartPosition(), dim.getEndPosition());
                            }
                        } else {
                            if (cDims == 0 && cIndexes > 0) {
                                log(Severity.ERROR, ALL_OR_NO_DIMS, dim.getStartPosition(), dim.getEndPosition());
                            }
                            ++cDims;
                        }
                    }
                    type = new ArrayTypeExpression(type, cDims + cIndexes, prev().getEndPosition());
                    if (cDims == 0 && cIndexes > 0) {
                        restore(mark);
                        return type;
                    }
                } catch (CompilerException error) {
                    branch.merge();
                    throw error;
                }
                branch.merge();
                break;
            }

            case COND:
                if (!peek().hasLeadingWhitespace()) {
                    type = new NullableTypeExpression(type, expect(Id.COND).getEndPosition());
                } else {
                    return type;
                }
                break;

            default:
                return type;
            }
        }
    }

    /**
     * Parse a type expression that is preceded by an annotation.
     *
     * <pre>{@code
     * PrefixTypeExpression
     *     ...
     *     Annotation PrefixTypeExpression
     *
     * ExtendedPrefixTypeExpression
     *     ...
     *     Annotation ExtendedPrefixTypeExpression
     *     ...
     * }</pre>
     *
     * @param fExtended  true to parse for the "extended" form instead of the "limited" form
     *
     * @return an AnnotatedTypeExpression
     */
    AnnotatedTypeExpression parseAnnotatedTypeExpression(boolean fExtended, boolean fHeader) {
        AnnotationExpression annotation = parseAnnotation(true);
        TypeExpression type = parseNonBiTypeExpression(fExtended, fHeader);

        return new AnnotatedTypeExpression(annotation, type);
    }

    /**
     * Parse a function type expression.
     *
     * <pre>{@code
     * # Note: in the case that the name precedes the ParameterTypeList, as in
     * #       "function Boolean process(Element)", the token stream is re-ordered such that the name is
     * #       deposited into the stream after the ParameterTypeList, and is not consumed by this
     * #       construction
     * FunctionTypeExpression
     *     "function" "conditional"-opt ReturnList ParameterTypeList
     * }</pre>
     *
     * @return a FunctionTypeExpression
     */
    FunctionTypeExpression parseFunctionTypeExpression() {
        return parseFunctionTypeExpression(false);
    }

    private FunctionTypeExpression parseFunctionTypeExpression(boolean header) {
        Token function = expect(Id.FUNCTION);

        // return values
        Token           conditional = match(Id.CONDITIONAL);
        List<Parameter> listReturn  = parseReturnList(header);

        // see if the parameters precede the name
        List<TypeExpression> listParam = parseParameterTypeList(false, header);

        if (listParam == null) {
            // name optionally comes before or after the parameters
            Token name = expect(Id.IDENTIFIER);
            listParam = parseParameterTypeList(true, header);

            // pretend the name is the next token (as if we didn't eat it already)
            putBack(name);
        }

        return new FunctionTypeExpression(function, conditional, listReturn, listParam, prev().getEndPosition());
    }

    /**
     * Parse a type expression in the form:
     *
     * <p>{@code name.name.name<param, param>.name!<param, param>}
     *
     * <pre>{@code
     * NamedTypeExpression
     *     NamedTypeExpressionPart
     *     NamedTypeExpression "." NamedTypeExpressionPart
     *
     * NamedTypeExpressionPart
     *     QualifiedName NoAutoNarrowModifier-opt TypeParameterTypeList-opt
     *
     * NoAutoNarrowModifier
     *     NoWhitespace "!"
     * }</pre>
     *
     * @param tokAccess  PUBLIC, PROTECTED, PRIVATE, STRUCT, or (usually) null
     *
     * @return a NamedTypeExpression
     */
    NamedTypeExpression parseNamedTypeExpression(Token tokAccess) {
        return parseNamedTypeExpression(tokAccess, false);
    }

    private NamedTypeExpression parseNamedTypeExpression(Token tokAccess, boolean fHeader) {
        NamedTypeExpression expr = null;
        do {
            if (expr != null) {
                // TODO check for annotations
            }

            // QualifiedName
            var names = new ArrayList<Token>();
            do {
                boolean hole = fHeader && f_cursor != NO_CURSOR && canRetainTypeSlot();
                Token name = hole ? cursorToken() : expect(Id.IDENTIFIER);
                names.add(name);
                // A cursor in a qualifier owns this token only; the remaining dotted suffix
                // stays in source. A trailing dot owns a zero-width insertion slot.
                if (fHeader && (hole || peek(Id.DOT) && name.getStartPosition() < f_cursor
                        && f_cursor <= name.getEndPosition())) {
                    var selected = expr == null
                            ? new NamedTypeExpression(null, names, tokAccess, null, null, name.getEndPosition())
                            : new NamedTypeExpression(expr, names, null, name.getEndPosition());
                    logIncomplete();
                    throw new IncompleteHeader(IncompleteStatement.forDeclarationType(selected, f_cursor));
                }
            } while (match(Id.DOT) != null);

            if (tokAccess != null && expr != null) {
                log(Severity.ERROR, NO_CHILD_ACCESS, tokAccess.getStartPosition(),
                        tokAccess.getEndPosition(), tokAccess);
            }

            // NoAutoNarrowModifier
            Token tokNarrow = !peek().hasLeadingWhitespace()
                    ? match(Id.NOT)
                    : null;

            if (tokNarrow != null && expr != null) {
                log(Severity.ERROR, NONNARROW_CHILD, tokNarrow.getStartPosition(),
                        tokNarrow.getEndPosition());
            }

            // TypeParameterTypeList
            List<TypeExpression> params = parseTypeParameterTypeList(false, true, fHeader);

            if (expr == null) {
                expr = new NamedTypeExpression(null, names, tokAccess, tokNarrow, params,
                        prev().getEndPosition());
            } else {
                expr = new NamedTypeExpression(expr, names, params, prev().getEndPosition());
            }
        } while (match(Id.DOT) != null);

        return expr;
    }

    /**
     * Parse a dot-delimited list of names.
     *
     * @param fRequired  pass true if the name is required; false if it is optional
     *
     * @return a list of zero or more identifier tokens
     */
    List<Token> parseQualifiedName(boolean fRequired) {
        if (!fRequired) {
            Token tokTest = match(Id.IDENTIFIER);
            if (tokTest == null) {
                return Collections.emptyList();
            } else {
                putBack(tokTest);
            }
        }

        return parseQualifiedName();
    }

    /**
     * Parse a dot-delimited list of names.
     *
     * <pre>{@code
     * QualifiedName
     *     Name
     *     QualifiedName "." Name
     * }</pre>
     *
     * @return a list of zero or more identifier tokens
     */
    List<Token> parseQualifiedName() {
        List<Token> names = new ArrayList<>();
        do {
            names.add(expect(Id.IDENTIFIER));
        } while (match(Id.DOT) != null);
        return names;
    }

    /**
     * Parse a sequence of modifiers, including annotations
     *
     * <pre>{@code
     * Modifiers
     *     Modifier
     *     Modifiers Modifier
     *
     * Modifier
     *     "static"
     *     AccessModifier
     *     Annotation
     *
     * AccessModifier
     *     "public"
     *     "protected"
     *     "private"
     *
     * # the argument list belongs to the annotation only if no whitespace precedes its "("
     * Annotation
     *     "@" QualifiedName
     *     "@" QualifiedName NoWhitespace ArgumentList
     * }</pre>
     *
     * @return a List&lt;Token | Annotation&gt;
     */
    List[] parseModifiers() {
        return parseModifiers(false);
    }

    /**
     * Mostly a continuation of the above, but also supporting the following parsing:
     *
     * <pre>{@code
     * PropertyModifiers
     *     PropertyModifier
     *     PropertyModifiers PropertyModifier
     *
     * PropertyModifier
     *     "static"
     *     PropertyAccessModifier
     *     Annotation
     *
     * PropertyAccessModifier
     *     AccessModifier
     *     AccessModifier "/" AccessModifier
     * }</pre>
     *
     * <p>Also verifies that modifiers are not repeated or obviously conflicting.
     *
     * @param couldBeProperty
     *
     * @return a List&lt;Token | Annotation | '/'&gt; (in the case of a property, there could be
     *         something like "static, public, '/', private")
     */
    List[] parseModifiers(boolean couldBeProperty) {
        List<Token>                modifiers   = null;
        List<AnnotationExpression> annotations = null;
        boolean                    err         = false;
        Token                      access      = null;
        while (true) {
            switch (peek().getId()) {
            case STATIC:
            case PUBLIC:
            case PROTECTED:
            case PRIVATE:
                Token   modifier = current();
                boolean isAccess = modifier.getId() != Id.STATIC;
                if (modifiers == null) {
                    modifiers = new ArrayList<>();
                } else if (!err && modifiers.contains(modifier)) {
                    err = true;
                    log(Severity.ERROR, REPEAT_MODIFIER, modifier.getStartPosition(),
                            modifier.getEndPosition(), modifier);
                } else if (!err && isAccess && access != null) {
                    err = true;
                    log(Severity.ERROR, MODIFIER_CONFLICT, modifier.getStartPosition(),
                            modifier.getEndPosition(), access, modifier);
                }
                modifiers.add(modifier);
                if (couldBeProperty && peek(Id.DIV)) {
                    modifiers.add(expect(Id.DIV));
                    Token second = match(Id.PUBLIC);
                    if (second == null) {
                        second = match(Id.PROTECTED);
                        if (second == null) {
                            second = expect(Id.PRIVATE);
                        } else if (modifier.getId() == Id.PRIVATE) {
                            // cannot be private/protected
                            log(Severity.ERROR, MODIFIER_CONFLICT, modifier.getStartPosition(),
                                    modifier.getEndPosition(), modifier, second);
                        }
                    } else if (modifier.getId() != Id.PUBLIC) {
                        // cannot be protected/public or private/public
                        log(Severity.ERROR, MODIFIER_CONFLICT, modifier.getStartPosition(),
                                modifier.getEndPosition(), modifier, second);
                    }
                    modifiers.add(second);
                }
                if (isAccess) {
                    access = modifier;
                }
                break;

            case AT:
                if (annotations == null) {
                    annotations = new ArrayList<>();
                }
                annotations.add(parseAnnotation(true));
                break;

            default:
                return (modifiers != null || annotations != null)
                        ? new List[] {modifiers, annotations}
                        : null;
            }
        }
    }

    /**
     * Parse an annotation.
     *
     * <pre>{@code
     * # the argument list belongs to the annotation only if no whitespace precedes its "("
     * Annotation
     *     "@" QualifiedName
     *     "@" QualifiedName NoWhitespace ArgumentList
     * }</pre>
     *
     * @param required  true iff the annotation is required
     *
     * @return an annotation, or null if no annotation was encountered
     */
    AnnotationExpression parseAnnotation(boolean required) {
        long lStartPos = peek().getStartPosition();
        if (match(Id.AT, required) == null) {
            return null;
        }

        // while the annotation is technically a named type expression, it only allows a qualified
        // name (and none of the other things that are normally allowed in a named type expression)
        NamedTypeExpression type = new NamedTypeExpression(null, parseQualifiedName(),
                null, null, null, prev().getEndPosition());

        // a trailing argument list is only assumed to be part of the annotation if there is
        // no whitespace separating the annotation from the arguments
        List<Expression> args = null;
        Token token = peek();
        if (token != null && token.getId() == Id.L_PAREN && !token.hasLeadingWhitespace()) {
            args = parseArgumentList(true, false, false);
        }

        long lEndPos = args == null ? type.getEndPosition() : prev().getEndPosition();
        return new AnnotationExpression(type, args, lStartPos, lEndPos);
    }

    /**
     * If the next token is a &quot;&lt;&quot;, then parse a list of formal type parameters.
     *
     * <pre>{@code
     * # T0D0 CP trailing comma support (the parser takes none here yet)
     * TypeParameterList
     *     "<" TypeParameters-opt ">"
     *
     * TypeParameters
     *     TypeParameter
     *     TypeParameters "," TypeParameter
     *
     * TypeParameter
     *     Name TypeParameterConstraint-opt
     *
     * TypeParameterConstraint
     *     "extends" ExtendedTypeExpression
     * }</pre>
     *
     * @param required  true iff the angle brackets are required
     *
     * @return a list of zero or more type parameters, or null if there were no angle brackets
     */
    List<Parameter> parseTypeParameterList(boolean required) {
        return parseTypeParameterList(required, false);
    }

    private List<Parameter> parseTypeParameterList(boolean required, boolean header) {
        List<Parameter> typeParams = null;
        if (match(Id.COMP_LT, required) != null) {
            typeParams = new ArrayList<>();
            boolean first = true;
            while (match(Id.COMP_GT) == null) {
                if (first) {
                    first = false;
                } else {
                    expect(Id.COMMA);
                }

                Token          param = expect(Id.IDENTIFIER);
                TypeExpression type  = null;
                if (match(Id.EXTENDS) != null) {
                    try {
                        type = header ? parseDeclarationType(true) : parseExtendedTypeExpression();
                    } catch (IncompleteHeader error) {
                        Parameter formal = new Parameter(new BadTypeExpression(error.writtenType.copyTree()), param);
                        throw error.withFormals(Stream.concat(typeParams.stream(), Stream.of(formal)).toList());
                    }
                }
                typeParams.add(new Parameter(type, param));
            }
        }
        return typeParams;
    }

    /**
     * For a parameterized type, parse the list of the types of its type parameters. For example,
     * for {@code Map<String, Int>}, this would parse the "{@code <String, Int>}" portion and
     * produce a list of two types: {@code String, Int}.
     *
     * <pre>{@code
     * TypeParameterTypeList
     *     "<" TypeExpressionList-opt ">"
     *
     * # T0D0 CP trailing comma support (the parser takes none here yet)
     * TypeExpressionList
     *     TypeExpressionListElement
     *     TypeExpressionList "," TypeExpressionListElement
     *
     * # a type sequence type does not nest: its elements are types
     * TypeExpressionListElement
     *     "<" ExtendedTypeExpressions-opt ">"                         # indicates a "type sequence type"
     *     ExtendedTypeExpression
     *
     * ExtendedTypeExpressions
     *     ExtendedTypeExpression
     *     ExtendedTypeExpressions "," ExtendedTypeExpression
     * }</pre>
     *
     * @param required  true iff the angle brackets are required
     *
     * @return a list of zero or more types, or null if there were no angle brackets
     */
    List<TypeExpression> parseTypeParameterTypeList(boolean required, boolean fAllowTypeSequence) {
        return parseTypeParameterTypeList(required, fAllowTypeSequence, false);
    }

    private List<TypeExpression> parseTypeParameterTypeList(boolean required, boolean fAllowTypeSequence,
                                                           boolean fHeader) {
        List<TypeExpression> types = null;
        if (match(Id.COMP_LT, required) != null) {
            retainEmptyTypeArgument(fHeader);
            if (match(Id.COMP_GT) != null) {
                types = Collections.emptyList();
            } else {
                types = parseTypeExpressionList(fAllowTypeSequence, fHeader);
                expectHeaderTypeClose(Id.COMP_GT, types, fHeader);
            }
        }
        return types;
    }

    /**
     * Parse a list of type expressions.
     *
     * <pre>{@code
     * # T0D0 CP trailing comma support (the parser takes none here yet)
     * TypeExpressionList
     *     TypeExpressionListElement
     *     TypeExpressionList "," TypeExpressionListElement
     *
     * # a type sequence type does not nest: its elements are types
     * TypeExpressionListElement
     *     "<" ExtendedTypeExpressions-opt ">"                         # indicates a "type sequence type"
     *     ExtendedTypeExpression
     *
     * ExtendedTypeExpressions
     *     ExtendedTypeExpression
     *     ExtendedTypeExpressions "," ExtendedTypeExpression
     * }</pre>
     *
     * @return a list of type expressions
     */
    List<TypeExpression> parseTypeExpressionList(boolean fAllowTypeSequence) {
        return parseTypeExpressionList(fAllowTypeSequence, false);
    }

    private List<TypeExpression> parseTypeExpressionList(boolean fAllowTypeSequence, boolean fHeader) {
        List<TypeExpression> types = new ArrayList<>();
        while (true) {
            if (!types.isEmpty() && match(Id.COMMA) == null) {
                return types;
            }

            retainEmptyTypeArgument(fHeader);

            if (fAllowTypeSequence && peek(Id.COMP_LT)) {
                Token tokStart = peek();
                List<TypeExpression> listSeq = parseTypeParameterTypeList(true, false, fHeader);
                Token tokEnd = prev();
                types.add(new TupleTypeExpression(listSeq, tokStart.getStartPosition(), tokEnd.getEndPosition()));
            } else {
                types.add(parseIntersectingTypeExpression(true, fHeader));
            }
        }
    }

    /**
     * An explicit empty generic slot has no invented type expression or generic owner.
     */
    private void retainEmptyTypeArgument(boolean header) {
        if (header && f_cursor != NO_CURSOR && canRetainTypeSlot()) {
            throw incompleteHeader();
        }
    }

    /**
     * Only explicit cursor probes can select an empty type slot at a grammar boundary.
     */
    private boolean canRetainTypeSlot() {
        return canRecover()
                && prev().getEndPosition() <= f_cursor
                && f_cursor <= (eof() ? m_source.getPosition() : peek().getStartPosition())
                && (switch (peek().getId()) {
                    case COMP_GT, COMP_GTEQ, SHR, SHR_ASN, USHR, USHR_ASN, BIT_OR, ADD, SUB -> true;
                    case IDENTIFIER -> f_cursor < peek().getStartPosition();
                    default -> canRetainIncomplete();
                });
    }

    /**
     * Parse a list of package injections, starting with the opening parenthesis.
     *
     * <pre>{@code
     * ResourceList
     *     "inject" "(" ResourceListContents-opt ")"
     *
     * ResourceListContents
     *     Resources ","-opt
     *
     * Resources
     *     Resource
     *     Resources "," Resource
     *
     * Resource
     *     TypeExpression ResourceFinish
     *
     * ResourceFinish
     *     Name
     *     "_"
     * }</pre>
     *
     * @return a list of Parameter objects, or  null if no "inject" clause is encountered
     */
    List<Parameter> parseResourceList() {
        if (match(Id.INJECT) == null) {
            return null;
        }

        List<Parameter> resources = new ArrayList<>();
        expect(Id.L_PAREN);

        // check for an empty list of resources
        if (match(Id.R_PAREN) != null) {
            return resources;
        }

        do {
            TypeExpression type = parseTypeExpression();
            Token          name = expectNameOrAny();
            resources.add(new Parameter(type, name));
        } while (match(Id.R_PAREN, (match(Id.COMMA) == null)) == null);
        return resources;
    }

    /**
     * Parse a sequence of parameters, starting with the opening parenthesis.
     *
     * <pre>{@code
     * ParameterList
     *     "(" ")"
     *     "(" Parameters ","-opt ")"
     *
     * Parameters
     *     Parameter
     *     Parameters "," Parameter
     *
     * Parameter
     *     TypeExpression Name DefaultValue-opt
     *
     * DefaultValue
     *     "=" Expression
     * }</pre>
     *
     * @param required  true iff the parenthesis are required
     *
     * @return a list of Parameter objects, or null if no parenthesis were encountered
     */
    List<Parameter> parseParameterList(boolean required) {
        List<Parameter> params = null;
        if (match(Id.L_PAREN, required) != null) {
            params = new ArrayList<>();
            if (f_cursor != NO_CURSOR && canRetainIncomplete()) {
                throw incompleteHeader();
            }
            if (match(Id.R_PAREN) == null) {
                while (true) {
                    TypeExpression type = parseDeclarationType();
                    var missingName = declarationNameSlot(type);
                    if (missingName.isPresent()) {
                        logIncomplete();
                        throw new IncompleteHeader(missingName.orElseThrow());
                    }
                    Token      name  = expect(Id.IDENTIFIER);
                    Expression value = null;
                    if (match(Id.ASN) != null) {
                        value = parseExpression();
                    }
                    params.add(new Parameter(type, name, value));
                    Token comma = match(Id.COMMA);
                    if (comma != null && f_cursor != NO_CURSOR && canRetainIncomplete()) {
                        throw incompleteHeader();
                    }
                    if ((comma == null ? expectPartialClose(Id.R_PAREN, params) : match(Id.R_PAREN)) != null) {
                        break;
                    }
                }
            }
        }
        return params;
    }

    /**
     * A header type prefix is queried in its enclosing declaration, never as a value.
     */
    private TypeExpression parseDeclarationType() {
        return parseDeclarationType(false);
    }

    /**
     * Only a grammar position that requires a name may retain an empty name slot. In a method
     * body, a bare expression followed by whitespace is not evidence of a variable declaration.
     * Keep the complete written type as syntax; no parameter or property is registered.
     */
    private Optional<IncompleteStatement> declarationNameSlot(TypeExpression type) {
        return f_cursor != NO_CURSOR && canRecover() && !(type instanceof BadTypeExpression)
                && prev().getEndPosition() < f_cursor
                && f_cursor <= (eof() ? m_source.getPosition() : peek().getStartPosition())
                && m_source.toString(prev().getEndPosition(), f_cursor).isBlank()
                && (eof() || switch (peek().getId()) {
                    case ASN, SEMICOLON, R_CURLY, R_PAREN, COMMA -> true;
                    default -> false;
                })
                ? Optional.of(IncompleteStatement.forDeclarationName(type, prev(), f_cursor))
                : Optional.empty();
    }

    private TypeExpression parseDeclarationType(boolean extended) {
        if (f_cursor != NO_CURSOR && canRetainIncomplete()) {
            throw incompleteHeader();
        }
        boolean header = f_cursor != NO_CURSOR && canRecover();
        TypeExpression type = parseIntersectingTypeExpression(extended, header);
        if (header) {
            var prefix = declarationTypePrefix(type);
            if (prefix.isPresent()) {
                logIncomplete();
                throw new IncompleteHeader(IncompleteStatement.forDeclarationType(prefix.orElseThrow(),
                        f_cursor), type, List.of());
            }
        }
        return type;
    }

    /**
     * Select a written type name, including a generic base whose arguments follow the cursor. The
     * caller transfers this original node into the cursor site; ordinary adoption and cloning
     * then own it. This is syntax selection, not validation of the enclosing type's constraints.
     */
    private Optional<NamedTypeExpression> declarationTypePrefix(TypeExpression type) {
        if (type instanceof NamedTypeExpression named && named.getModule() == null
                && named.getNameToken() != null && named.getNameToken().getStartPosition() < f_cursor
                && f_cursor <= named.getNameToken().getEndPosition()) {
            return Optional.of(named);
        }
        var types = type instanceof FunctionTypeExpression function
                ? Stream.concat(function.getReturnValues().stream().map(Parameter::getType),
                        function.getParamTypes().stream())
                : type.childStream().filter(TypeExpression.class::isInstance).map(TypeExpression.class::cast);
        return types.flatMap(child -> declarationTypePrefix(child).stream()).findFirst();
    }

    /**
     * Missing type closers are tolerated only around a selected header prefix,
     * never in normal parsing.
     */
    private void expectHeaderTypeClose(Id close, List<TypeExpression> types, boolean header) {
        if (match(close) != null) {
            return;
        }
        if (header && canRecover()
                && (atMissingClose() || peek(Id.IDENTIFIER) || peek(Id.COMP_GT))
                && types.stream().anyMatch(type -> declarationTypePrefix(type).isPresent())) {
            return;
        }
        expect(close);
    }

    private IncompleteHeader incompleteHeader() {
        return new IncompleteHeader(cursorSite());
    }

    /**
     * @return whether this parse may recover from or retain incomplete syntax: it is not
     *         speculating, not avoiding recovery and not aborted
     */
    private boolean canRecover() {
        return m_cSpeculating == 0 && !m_fAvoidRecovery && !f_errs.get().isAbortDesired();
    }

    /**
     * A zero-width name token at the cursor, for a slot where nothing is written yet.
     */
    private Token cursorToken() {
        return new Token(f_cursor, f_cursor, Id.IDENTIFIER, "");
    }

    /**
     * Report the incomplete expression at the cursor.
     */
    private void logIncomplete() {
        log(Severity.ERROR, INCOMPLETE_EXPRESSION, f_cursor, f_cursor);
    }

    /**
     * Report the incomplete expression and retain an empty name site at the cursor.
     */
    private IncompleteStatement cursorSite() {
        logIncomplete();
        return new IncompleteStatement(cursorToken(), f_cursor, INCOMPLETE_EXPRESSION);
    }

    /**
     * Unwinds header parsing while carrying the incomplete site,
     * written type and formal parameters.
     */
    private static class IncompleteHeader extends CompilerException {
        private IncompleteHeader(IncompleteStatement site) {
            this(site, site.getTarget(), List.of());
        }

        private IncompleteHeader(IncompleteStatement site, Expression writtenType, List<Parameter> formals) {
            super("Incomplete declaration header");
            this.site = site;
            this.formals = formals;
            this.writtenType = writtenType;
        }

        private static List<Parameter> formalsOf(CompilerException error) {
            return error instanceof IncompleteHeader incomplete ? incomplete.formals : List.of();
        }

        private IncompleteHeader withFormals(List<Parameter> parameters) {
            return parameters == null ? this : new IncompleteHeader(site, writtenType,
                    Stream.concat(formals.stream(), parameters.stream()).distinct().toList());
        }

        @Serial
        private static final long serialVersionUID = 1L;

        private final transient IncompleteStatement site;
        private final transient List<Parameter> formals;
        private final transient Expression writtenType;
    }

    /**
     * Keep a type's real body for structure, but never register an unfinished inheritance header.
     */
    private TypeCompositionStatement retainTypeDeclaration(Mark header, long start, Token category,
            Token name, List<Token> qualified, List<IncompleteStatement> sites, CompilerException error) {
        if (skipDeclarationHeader(header, error)) {
            StatementBlock body = parseTypeCompositionBody(category);
            return new IncompleteTypeCompositionStatement(m_source, category, name, qualified, body,
                    start, body.getEndPosition(), sites, IncompleteHeader.formalsOf(error));
        }
        return new IncompleteTypeCompositionStatement(m_source, category, name, qualified, null,
                start, retainedDeclarationEnd(sites), sites,
                IncompleteHeader.formalsOf(error));
    }

    /**
     * Retain only the known declaration name and source extent. A brace or semicolon bounds
     * this recovery; the body is skipped as one unit so its names cannot leak into the owner.
     * Unfinished parameter syntax never registers a partial method signature.
     */
    private IncompleteDeclarationStatement retainDeclaration(Mark header, long start, Token name,
            IncompleteDeclarationStatement.Kind kind, List<IncompleteStatement> sites, CompilerException error) {
        if (skipDeclarationHeader(header, error)) {
            current();
            // Consume the body by brace depth so missing parameter delimiters cannot eat
            // its siblings. current() also preserves the actual closing token's range.
            int depth = 1;
            while (depth > 0 && !eof()) {
                if (f_errs.get().isAbortDesired()) {
                    throw error;
                }
                switch (current().getId()) {
                case L_CURLY -> ++depth;
                case R_CURLY -> --depth;
                default -> {}
                }
            }
        }
        return new IncompleteDeclarationStatement(kind, name, start, retainedDeclarationEnd(sites), sites,
                IncompleteHeader.formalsOf(error));
    }

    /**
     * Rewind to an unfinished declaration's header and skip the rest of it, up to the end of the
     * enclosing block, a semicolon, which this consumes, or an opening brace, which it does not.
     *
     * @param header  the start of the declaration's header
     * @param error   the failure that stopped the header, thrown again when this cannot recover
     *
     * @return true iff an opening brace ends the header
     */
    private boolean skipDeclarationHeader(Mark header, CompilerException error) {
        if (!canRecover()) {
            throw error;
        }
        restore(header);
        while (!eof() && !peek(Id.R_CURLY)) {
            if (f_errs.get().isAbortDesired()) {
                throw error;
            }
            if (peek(Id.L_CURLY)) {
                return true;
            }
            if (match(Id.SEMICOLON) != null) {
                return false;
            }
            current();
        }
        return false;
    }

    /**
     * An empty name slot at EOF includes the whitespace after its last written type token.
     */
    private long retainedDeclarationEnd(List<IncompleteStatement> sites) {
        return sites.stream().mapToLong(IncompleteStatement::getEndPosition).reduce(prev().getEndPosition(), Math::max);
    }

    /**
     * Declaration return slots select types without publishing an unfinished callable.
     */
    private List<Parameter> parseDeclarationReturns() {
        if (f_cursor == NO_CURSOR) {
            return parseReturnList();
        }
        if (match(Id.VOID) != null) {
            return List.of();
        }
        if (match(Id.L_PAREN) == null) {
            return List.of(new Parameter(parseDeclarationType()));
        }
        var returns = new ArrayList<Parameter>();
        do {
            returns.add(new Parameter(parseDeclarationType(), matchNameOrAny()));
        } while (match(Id.R_PAREN, match(Id.COMMA) == null) == null);
        return returns;
    }

    /**
     * Parse a list of parameter types (without parameter names).
     *
     * <pre>{@code
     * ParameterTypeList
     *     "(" ExtendedTypeExpressions-opt ")"
     *
     * ExtendedTypeExpressions
     *     ExtendedTypeExpression
     *     ExtendedTypeExpressions "," ExtendedTypeExpression
     * }</pre>
     *
     * @param required
     * @return
     */
    List<TypeExpression> parseParameterTypeList(boolean required) {
        return parseParameterTypeList(required, false);
    }

    private List<TypeExpression> parseParameterTypeList(boolean required, boolean header) {
        List<TypeExpression> types = null;
        if (match(Id.L_PAREN, required) != null) {
            types = peek(Id.R_PAREN)
                    ? Collections.emptyList()
                    : parseTypeExpressionList(false, header);
            expectHeaderTypeClose(Id.R_PAREN, types, header);
        }
        return types;
    }

    /**
     * Parse an argument list.
     *
     * <pre>{@code
     * ArgumentList
     *     "(" ")"
     *     "(" Arguments ","-opt ")"
     *
     * Arguments
     *     Argument
     *     Arguments "," Argument
     *
     * Argument
     *     NamedArgument-opt ArgumentExpression
     *
     * # note: the "_" argument allows functions to specify arguments that they are NOT binding
     * ArgumentExpression
     *     "_"
     *     "<" TypeExpression ">" "_"
     *     Expression
     *
     * NamedArgument
     *     Name "="
     * }</pre>
     *
     *
     * @param required        true iff the parenthesis are required
     * @param allowCurrying   true iff the "?" argument and its variations are allowed
     * @param allowArraySize  true iff the argument(s) can be inside '[' and ']'
     *
     * @return a list of arguments, or null if no parenthesis were encountered
     */
    List<Expression> parseArgumentList(boolean required, boolean allowCurrying, boolean allowArraySize) {
        Token.Id idClose;
        boolean  fArray = false;
        switch (peek().getId()) {
        case L_PAREN:
            expect(Id.L_PAREN);
            idClose = Id.R_PAREN;
            break;

        case L_SQUARE:
            if (!allowArraySize) {
                return null;
            }

            expect(Id.L_SQUARE);
            idClose = Id.R_SQUARE;
            fArray  = true;
            break;

        default:
            if (required) {
                // this generates an error for the missing arguments list
                expect(Id.L_PAREN);
            }
            return null;
        }

        return parseArguments(idClose, allowCurrying, fArray);
    }

    /**
     * Parse the arguments that follow the opening token of an argument list, through its closing
     * token.
     *
     * @param idClose        the token that closes the argument list
     * @param allowCurrying  true iff the "_" argument and its variations are allowed
     * @param fArray         true iff the arguments are inside '[' and ']'
     *
     * @return the list of arguments
     */
    private List<Expression> parseArguments(Id idClose, boolean allowCurrying, boolean fArray) {
        List<Expression> args = new ArrayList<>();
        if (match(idClose) == null) {
            do {
                args.add(parseArgument(allowCurrying, fArray));
            } while (match(idClose, (match(Id.COMMA) == null)) == null);
        }

        return args;
    }

    /**
     * Parse one argument, shared by calls, constructors and annotation argument lists.
     */
    private Expression parseArgument(boolean allowCurrying, boolean fArray) {
        return parseArgument(allowCurrying, fArray, false);
    }

    private Expression parseArgument(boolean allowCurrying, boolean fArray, boolean partial) {
        Token label = null;
        if (!fArray) {
            // special case where the parameter names are being specified with the arguments
            if (peek(Id.IDENTIFIER)) {
                Token name = expect(Id.IDENTIFIER);
                if (match(Id.ASN) == null) {
                    // oops, it wasn't a "name=value" argument
                    putBack(name);
                } else {
                    label = name;
                }
            }
        }

        if (partial && canRetainIncomplete() && peek(Id.COMMA)) {
            Expression hole = new IncompleteExpression(cursorSite());
            return label == null ? hole : new LabeledExpression(label, hole);
        }
        if (partial && label != null && endsAt(f_cursor)) {
            throw new IncompleteArgument(label);
        }
        Expression expr;
        if (allowCurrying && !fArray) {
            switch (peek().getId()) {
            case ANY: {
                // one of two cases: an unbound argument, or a lambda whose one parameter is
                // ignored
                Token tokUnbound = expect(Id.ANY);
                if (peek(Id.LAMBDA)) {
                    putBack(tokUnbound);
                    expr = parseExpression();
                } else {
                    expr = new NonBindingExpression(tokUnbound.getStartPosition(),
                            tokUnbound.getEndPosition(), null);
                }
                break;
            }

            case COMP_LT: {
                Token          tokOpen    = expect(Id.COMP_LT);
                TypeExpression type       = parseTypeExpression();
                Token          tokClose   = expect(Id.COMP_GT);
                Token          tokUnbound = expect(Id.ANY);
                expr = new NonBindingExpression(tokOpen.getStartPosition(),
                        tokUnbound.getEndPosition(), type);
                break;
            }

            default:
                expr = partial ? parsePartialValue() : parseExpression();
                break;
            }
        } else {
            expr = partial ? parsePartialValue() : parseExpression();
        }

        return label == null ? expr : new LabeledExpression(label, expr);
    }

    /**
     * Retain the opening token and separators only for the explicit partial-analysis parser.
     */
    private Expression parseInvocation(Expression callee) {
        if (!f_partialAnalysis) {
            // only a call takes an async argument list, "^(" ... ")"
            boolean          async = match(Id.ASYNC_PAREN) != null;
            List<Expression> args  = async
                    ? parseArguments(Id.R_PAREN, true, false)
                    : parseArgumentList(true, true, false);
            return new InvocationExpression(callee, async, args, prev().getEndPosition());
        }

        boolean          async = peek(Id.ASYNC_PAREN);
        List<Expression> args  = parsePartialArguments(callee, true);
        return new InvocationExpression(callee, async, args, prev().getEndPosition());
    }

    /**
     * Shared cursor syntax for ordinary calls and constructor arguments.
     */
    private List<Expression> parsePartialArguments(Expression callee, boolean allowBindings) {
        boolean array = callee instanceof NewExpression && peek(Id.L_SQUARE);
        Id      close = array ? Id.R_SQUARE : Id.R_PAREN;
        Token   open  = array || allowBindings && peek(Id.ASYNC_PAREN) ? current() : expect(Id.L_PAREN);
        var args = new ArrayList<Expression>();
        var separators = new ArrayList<Token>();
        boolean incomplete = containsCursorHole(callee);
        if (endsAt(f_cursor) && !peek(Id.COMMA)) {
            match(close);
            throw incomplete(callee, open, args, separators);
        }
        if (match(close) == null) {
            while (true) {
                Expression argument;
                try {
                    argument = parseArgument(allowBindings, array, f_cursor != NO_CURSOR);
                } catch (IncompleteArgument e) {
                    match(close);
                    logIncomplete();
                    throw new IncompleteSyntax(IncompleteStatement.forNamedArgument(
                            callee, open, args, separators, f_cursor, e.name));
                }
                Expression value = argument instanceof LabeledExpression labeled
                        ? labeled.getUnderlyingExpression() : argument;
                // A direct final argument prefix belongs to this call's fitting context. Keep
                // its token rather than validating it as a value or retaining a second site.
                // Compound/member expressions and slots before later arguments keep their sites.
                if (value instanceof IncompleteExpression partial && partial.getSite().isNameCompletion()
                        && endsAt(f_cursor) && !peek(Id.COMMA)) {
                    match(close);
                    throw new IncompleteSyntax(IncompleteStatement.forArgPrefix(callee, open,
                            args, separators, f_cursor,
                            argument instanceof LabeledExpression labeled ? labeled.getNameToken() : null,
                            partial.getSite().getMemberName().orElseThrow()));
                }
                args.add(argument);
                if (containsCursorHole(value)) {
                    incomplete = true;
                }
                Token comma = match(Id.COMMA);
                if (comma != null) {
                    separators.add(comma);
                }
                if (endsAt(f_cursor)) {
                    match(close);
                    throw incomplete(callee, open, args, separators);
                }
                if (comma == null && incomplete && !peek(close) && atMissingClose()) {
                    break;
                }
                if (match(close, comma == null) != null) {
                    break;
                }
            }
        }
        if (incomplete) {
            throw incomplete(callee, open, args, separators);
        }
        return args;
    }

    private boolean canRetainIncomplete() {
        return canRetainIncompleteAt(f_cursor);
    }

    /**
     * A mid-token value cursor uses the same recovery boundary after its complete written token.
     */
    private boolean canRetainIncompleteAt(long cursor) {
        return canRetainIncompleteAt(cursor, false);
    }

    /**
     * A selected member name can precede a call whose arguments must still be parsed and owned.
     */
    private boolean canRetainIncompleteAt(long cursor, boolean allowCall) {
        if (!f_partialAnalysis || !canRecover()) {
            return false;
        }
        if (cursor == NO_CURSOR) {
            return eof();
        }
        return prev().getEndPosition() <= cursor
                && cursor <= (eof() ? m_source.getPosition() : peek().getStartPosition())
                && (eof() || switch (peek().getId()) {
                    case R_CURLY, SEMICOLON, R_PAREN, R_SQUARE, COMMA, COLON, L_CURLY -> true;
                    case ADD, SUB, MUL, DIV, MOD, DIVREM, SHL, SHR, USHR,
                         BIT_AND, BIT_OR, BIT_XOR, COND_AND, COND_OR, COND_XOR,
                         COMP_EQ, COMP_NEQ, COMP_LT, COMP_LTEQ, COMP_GT, COMP_GTEQ,
                         COMP_ORD, COND_ELSE -> prev().getId() == Id.IDENTIFIER;
                    case COND -> prev().getId() == Id.IDENTIFIER && peek().hasLeadingWhitespace();
                    case L_PAREN, ASYNC_PAREN -> allowCall;
                    default -> false;
                });
    }

    /**
     * Whether the operation being typed at the cursor ends there: the next token ends it, or the
     * cursor ends a line that the next token cannot continue.
     *
     * @param cursor  the position after the operation's last written token, or the cursor itself
     *
     * @return whether partial analysis retains the operation as the cursor's site
     */
    private boolean endsAt(long cursor) {
        return endsAt(cursor, false);
    }

    /**
     * A selected member name can also end before a call whose arguments must still be parsed.
     */
    private boolean endsAt(long cursor, boolean allowCall) {
        return canRetainIncompleteAt(cursor, allowCall) || atLineEnd(cursor);
    }

    /**
     * What is being typed at the end of its line, before code on a later line that cannot continue
     * it, ends there: the later line is the next statement, not the rest of a name, a member
     * access, a value or a call's arguments. Without this, what is typed and that statement parse
     * as one, which is an error, and the cursor has no site. A cursor after a comment at the line's
     * end is in the comment, not at the end of the code.
     */
    private boolean atLineEnd(long cursor) {
        if (!f_partialAnalysis || !canRecover() || cursor == NO_CURSOR || eof()) {
            return false;
        }
        Token next = peek();
        return prev().getEndPosition() <= cursor && cursor <= next.getStartPosition()
                && Source.calculateLine(next.getStartPosition()) > Source.calculateLine(cursor)
                && m_source.toString(prev().getEndPosition(), cursor).isBlank()
                && switch (next.getId()) {
                    case DOT, L_PAREN, ASYNC_PAREN, L_SQUARE, COND,
                         ADD, SUB, MUL, DIV, MOD, DIVREM, SHL, SHR, USHR,
                         BIT_AND, BIT_OR, BIT_XOR, COND_AND, COND_OR, COND_XOR,
                         COMP_EQ, COMP_NEQ, COMP_LT, COMP_LTEQ, COMP_GT, COMP_GTEQ,
                         COMP_ORD, COND_ELSE, ASN, AS, IS -> false;
                    default -> true;
                };
    }

    /**
     * Retain enclosing syntax around a cursor hole at a statement/outer-delimiter boundary.
     * The existing incomplete-expression diagnostic covers the hole and its missing suffix;
     * this zero-width end marker neither edits the source nor consumes an enclosing delimiter.
     * Without that hole, ordinary parsing (including speculation and error budgets) still fails.
     */
    private Token expectPartialClose(Id close, List<? extends AstNode> expressions) {
        Token token = matchPartialClose(close, expressions);
        return token == null ? expect(close) : token;
    }

    private Token matchPartialClose(Id close, List<? extends AstNode> expressions) {
        Token token = match(close);
        if (token != null) {
            return token;
        }
        if (atMissingClose() && expressions.stream().anyMatch(this::containsCursorHole)) {
            long end = Math.max(f_cursor, prev().getEndPosition());
            return new Token(end, end, close);
        }
        return null;
    }

    private boolean atMissingClose() {
        return f_cursor != NO_CURSOR && canRecover()
                && (eof() || switch (peek().getId()) {
                    case SEMICOLON, R_CURLY, R_PAREN, R_SQUARE, L_CURLY -> true;
                    default -> false;
                });
    }

    /**
     * Query syntax ownership rather than caching cursor state on ordinary AST nodes.
     */
    private boolean containsCursorHole(AstNode node) {
        return f_cursor != NO_CURSOR && PartialSyntax.containsAt(node, f_cursor);
    }

    private IncompleteSyntax incomplete(Expression target, Token operator,
                                        List<Expression> arguments, List<Token> separators) {
        long   position = f_cursor == NO_CURSOR ? m_source.getPosition() : f_cursor;
        String code     = f_cursor == NO_CURSOR ? UNEXPECTED_EOF : INCOMPLETE_EXPRESSION;
        log(Severity.ERROR, code, position, position);
        return new IncompleteSyntax(
                new IncompleteStatement(target, operator, arguments, separators, position, code));
    }

    private IncompleteSyntax incomplete(Expression receiver, Token dot, Token memberName) {
        logIncomplete();
        return new IncompleteSyntax(new IncompleteStatement(
                receiver, dot, memberName, f_cursor, INCOMPLETE_EXPRESSION));
    }

    /**
     * Preserve the enclosing statement only when its whole value is the incomplete operation.
     */
    private Expression parsePartialValue() {
        long start = peek().getStartPosition();
        try {
            return parseExpression();
        } catch (IncompleteSyntax e) {
            return retainPartialValue(start, e);
        }
    }

    private Expression retainPartialValue(long start, IncompleteSyntax error) {
        if (f_cursor == NO_CURSOR || error.statement.getStartPosition() != start) {
            throw error;
        }
        return new IncompleteExpression(error.statement);
    }

    private void finishValueStatement(Expression value) {
        if (value instanceof IncompleteExpression || atMissingClose() && containsCursorHole(value)) {
            match(Id.SEMICOLON);
        } else {
            expect(Id.SEMICOLON);
        }
    }

    /**
     * Unwind to the enclosing statement without pretending the unfinished expression has a value.
     */
    private static class IncompleteSyntax extends CompilerException {
        private IncompleteSyntax(IncompleteStatement statement) {
            super("Incomplete expression");
            this.statement = statement;
        }

        @Serial
        private static final long serialVersionUID = 1L;

        private final transient IncompleteStatement statement;
    }

    /**
     * Unwind only to the owning call, retaining a written label without inventing a value.
     */
    private static class IncompleteArgument extends CompilerException {
        private IncompleteArgument(Token name) {
            super("Incomplete named argument");
            this.name = name;
        }

        @Serial
        private static final long serialVersionUID = 1L;

        private final transient Token name;
    }

    /**
     * Parse a declared list of return types.
     *
     * <pre>{@code
     * ReturnList
     *     "void"
     *     SingleReturnList
     *     "(" MultiReturnList ")"
     *
     * SingleReturnList
     *     TypeExpression
     *
     * MultiReturnList
     *     MultiReturns ","-opt
     *
     * MultiReturns
     *     MultiReturn
     *     MultiReturns "," MultiReturn
     *
     * MultiReturn
     *     TypeExpression Name-opt
     * }</pre>
     */
    List<Parameter> parseReturnList() {
        return parseReturnList(false);
    }

    private List<Parameter> parseReturnList(boolean header) {
        List<Parameter> listReturn;
        if (match(Id.VOID) != null) {
            listReturn = Collections.emptyList();
        } else if (match(Id.L_PAREN) == null) {
            listReturn = List.of(new Parameter(parseIntersectingTypeExpression(false, header)));
        } else {
            listReturn = new ArrayList<>();
            do {
                listReturn.add(new Parameter(parseIntersectingTypeExpression(false, header), matchNameOrAny()));
            } while (match(Id.R_PAREN, (match(Id.COMMA) == null)) == null);
        }
        return listReturn;
    }

    /**
     * Parse a sequence of version override clauses.
     *
     * <pre>{@code
     * VersionRequirement
     *     Version VersionOverrides-opt
     *
     * VersionOverrides
     *     VersionOverride
     *     VersionOverrides VersionOverride
     *
     * VersionOverride
     *     VersionOverrideVerb Versions
     *
     * VersionOverrideVerb
     *     "allow"
     *     "avoid"
     *     "prefer"
     *
     * # T0D0 CP trailing comma support (the parser takes none here yet)
     * Versions
     *     Version
     *     Versions "," Version
     * }</pre>
     *
     * @param required  true if a version requirement must be present next in the stream of tokens
     *
     * @return a list of version overrides, or null if no version requirement is encountered
     */
    List<VersionOverride> parseVersionRequirement(boolean required) {
        // start with the initial version requirement (no preceding verb)
        LiteralExpression exprVer = parseVersionLiteral(required);
        if (exprVer == null) {
            return null;
        }

        List<VersionOverride> overrides = new ArrayList<>();
        overrides.add(new VersionOverride(exprVer));

        Set<Version> setGood = new HashSet<>();
        Set<Version> setBad  = new HashSet<>();

        // the initial version requirement is obviously "good"
        setGood.add(exprVer.getVersion());

        // this is a little more complicated parsing because the keywords are context sensitive
        // (so we need to use match() to grab them)
        Token verb;
        while ((verb = match(Id.ALLOW )) != null ||
               (verb = match(Id.AVOID )) != null ||
               (verb = match(Id.PREFER)) != null) {
            boolean first = true;
            while (first || match(Id.COMMA) != null) {
                exprVer = parseVersionLiteral(true);
                overrides.add(new VersionOverride(verb, exprVer));

                Version ver = exprVer.getVersion();
                if ((verb.getId() == Id.AVOID ? setGood : setBad).contains(ver)) {
                    log(Severity.ERROR, Compiler.CONFLICTING_VERSIONS, verb.getStartPosition(),
                            prev().getEndPosition(), ver.toString());
                }
                (verb.getId() == Id.AVOID ? setBad : setGood).add(ver);

                first = false;
            }
        }

        return overrides;
    }

    /**
     * Parse a version literal.
     *
     * <pre>{@code
     * VersionString
     *     NonGASuffix
     *     VersionNumbers NoWhitespace VersionFinish-opt NoWhitespace Build-opt
     *
     * VersionNumbers
     *     DigitsNoUnderscores
     *     VersionNumbers NoWhitespace "." NoWhitespace DigitsNoUnderscores
     *
     * VersionFinish
     *     "-" NoWhitespace NonGASuffix
     *     "." NoWhitespace NonGASuffix
     *     NonGASuffix
     *
     * NonGASuffix
     *     NonGAPrefix NoWhitespace NonGAVersion-opt
     *
     * NonGAVersion
     *     "-" NoWhitespace DigitsNoUnderscores
     *     "." NoWhitespace DigitsNoUnderscores
     *     DigitsNoUnderscores
     *
     * NonGAPrefix         # note: not (!!!) case sensitive
     *     "dev"           # developer build (default compiler stamp)
     *     "ci"            # continuous integration build (automated build, automated test)
     *     "qc"            # build selected for internal Quality Control
     *     "alpha"         # build selected for external alpha test (pre-release)
     *     "beta"          # build selected for external beta test (pre-release)
     *     "rc"            # build selected as a release candidate (pre-release; GA pending)
     * }</pre>
     *
     * @param fRequired  true if a version requirement must be present next in the stream of tokens
     *
     * @return a VersionExpression
     */
    LiteralExpression parseVersionLiteral(boolean fRequired) {
        Token tokVer = match(Id.LIT_VERSION, fRequired);
        return tokVer == null ? null : new LiteralExpression(tokVer);
    }

    /**
     * Finish a block without consuming the synthetic EOF token. Missing braces are errors, but
     * completed declarations and statements remain useful to source tools. A speculative parse
     * still fails immediately, and cancellation/error budgets always stop recovery.
     */
    private boolean atBlockEnd(boolean fFileLevel) {
        if (f_errs.get().isAbortDesired()) {
            throw new CompilerException("Parsing aborted");
        }
        if (eof()) {
            // An explicit EOF cursor already reports its unfinished suffix, including containers.
            // Other cursors and ordinary parsing must still diagnose missing block braces.
            if (!fFileLevel && !f_errs.get().hasError(UNEXPECTED_EOF)
                    && !(f_cursor == m_source.getPosition()
                            && f_errs.get().hasError(INCOMPLETE_EXPRESSION))) {
                log(Severity.ERROR, UNEXPECTED_EOF, m_source.getPosition(), m_source.getPosition());
            }
            // Retain an end marker for recovered containers without advancing past EOF.
            m_tokenPrev = new Token(m_source.getPosition(), m_source.getPosition(), Id.R_CURLY);
            return true;
        }
        return match(Id.R_CURLY) != null;
    }

    /**
     * Drop one malformed statement and resume at a lexical statement boundary. Rewind to its
     * beginning so delimiters consumed by the failed parse cannot change the enclosing scope.
     * Always consume its first token before scanning, even if that token is a statement keyword.
     */
    private void recoverStatement(Mark start, CompilerException error) {
        if (!canRecover()) {
            throw error;
        }
        if (eof()) {
            return;
        }
        restore(start);
        Token token = current();
        switch (token.getId()) {
        case L_CURLY, L_PAREN, ASYNC_PAREN, L_SQUARE -> skipEnclosed(token.getId());
        default                                      -> skipToNextStatement();
        }
    }

    /**
     * Attempt to get out of whatever parsing mess we got ourselves into by
     * figuring out where the current statement ends, and starting anew from
     * there.
     */
    void skipToNextStatement() {
        while (!eof()) {
            switch (peek().getId()) {
            case SEMICOLON:
                next();
                return;

            case L_CURLY:
                skipEnclosed(current().getId());
                return;

            case L_PAREN:
            case ASYNC_PAREN:
            case L_SQUARE:
                skipEnclosed(current().getId());
                break;

            case R_CURLY:
                return;

            case ASSERT:
            case ASSERT_RND:
            case ASSERT_ARG:
            case ASSERT_BOUNDS:
            case ASSERT_TODO:
            case ASSERT_ONCE:
            case ASSERT_TEST:
            case ASSERT_DBG:
            case BREAK:
            case CONSTRUCT:
            case CONTINUE:
            case DO:
            case IF:
            case IMPORT:
            case RETURN:
            case SWITCH:
            case THROW:
            case TODO:
            case TRY:
            case TYPEDEF:
            case USING:
            case WHILE:
                return;

            default:
                Token category;
                if (       (category = match(Id.MODULE    )) != null
                        || (category = match(Id.PACKAGE   )) != null
                        || (category = match(Id.CLASS     )) != null
                        || (category = match(Id.INTERFACE )) != null
                        || (category = match(Id.SERVICE   )) != null
                        || (category = match(Id.CONST     )) != null
                        || (category = match(Id.ENUM      )) != null
                        || (category = match(Id.ANNOTATION)) != null
                        || (category = match(Id.MIXIN     )) != null) {
                    putBack(category);
                    return;
                }

                next();
                break;
            }
        }
    }

    /**
     * Skip some enclosed amount of code between some likely-balanced set of
     * parenthesis / curlies / brackets.
     *
     * @param idOpen  the opening parenthesis / curlies / brackets
     */
    void skipEnclosed(Id idOpen) {
        while (!eof()) {
            switch (peek().getId()) {
            case L_CURLY:
            case L_PAREN:
            case ASYNC_PAREN:
            case L_SQUARE:
                skipEnclosed(current().getId());
                break;

            case R_CURLY:
                if (idOpen == Id.L_CURLY) {
                    next();
                }
                // whether or not we were looking for a right curly, it is
                // likely to signify an end of something significant
                return;

            case R_PAREN:
                next();
                if (idOpen == Id.L_PAREN || idOpen == Id.ASYNC_PAREN) {
                    return;
                }
                break;

            case R_SQUARE:
                next();
                if (idOpen == Id.L_SQUARE) {
                    return;
                }
                break;

            default:
                next();
                break;
            }
        }
    }

    // ----- token stream handling ---------------------------------------------

    /**
     * Obtain the current token, but without advancing the token stream.
     *
     * @return the current token
     */
    protected Token peek() {
        Token token = m_tokenPutBack == null ? m_token : m_tokenPutBack;
        if (token == null) {
            // pretend there's one more closing curly brace
            m_token = token = new Token(m_source.getPosition(), m_source.getPosition(), Id.R_CURLY);
        }
        return token;
    }

    /**
     * Look for a token that matches the specified ID. Do not change the parsing position.
     *
     * @param id  the id of the token to match
     *
     * @return true iff the next token matches
     */
    protected boolean peek(Token.Id id) {
        return peek().getId() == id;
    }

    /**
     * Look for a token that is either an identifier or the "_" token. Do not change the parsing
     * position.
     *
     * @return true iff the next token is either an identifier or the "_" token
     */
    protected boolean peekNameOrAny() {
        Token.Id id = peek().getId();
        return id == Id.IDENTIFIER || id == Id.ANY;
    }

    /**
     * Obtain the current token, and then advance to the next token.
     *
     * @return the current token
     */
    protected Token current() {
        final Token token = peek();
        next();
        m_tokenPrev = token;
        return token;
    }

    /**
     * Advance to and obtain the next token.
     *
     * @return the next token (which is now the "current" token)
     */
    protected Token next() {
        if (m_tokenPutBack != null) {
            m_tokenPutBack = null;
            return m_token;
        }

        // weed out the comments (but store off the most recently encountered doc comment in case
        // anyone needs it later)
        while (m_lexer.hasNext()) {
            m_token = m_lexer.next();
            switch (m_token.getId()) {
            case ENC_COMMENT:
                String sComment = (String) m_token.getValue();
                if (sComment.startsWith("*")) {
                    m_doc = m_token;
                }
                break;

            case EOL_COMMENT:
                break;

            default:
                return m_token;
            }
        }

        if (m_token != null && m_token.getStartPosition() != m_token.getEndPosition()) {
            // pretend there's one more closing curly brace
            m_token = new Token(m_token.getEndPosition(), m_token.getEndPosition(), Id.R_CURLY);
            return m_token;
        }

        log(Severity.ERROR, UNEXPECTED_EOF, m_source.getPosition(), m_source.getPosition());
        throw new CompilerException("unexpected EOF");
    }

    /**
     * Rewind one token. This cannot be used to rewind more than one token; if more than one step
     * of look-ahead is required, use mark() and restore().
     *
     * @param token  the token to "put back", which should be the most recently obtained token
     */
    protected void putBack(Token token) {
        assert m_tokenPutBack == null;

        // undo context-sensitive keyword conversion
        token = token.desensitize();

        // undo peeling conversion
        Token tokenUnpeeled = token.anneal(m_token);
        if (tokenUnpeeled == null) {
            m_tokenPutBack = token;
        } else {
            m_token = tokenUnpeeled;
        }
    }

    protected static class Mark {
        long  pos;
        Token token;
        Token putBack;
        Token lastMatch;
        Token doc;
    }

    protected Mark mark() {
        Mark mark = new Mark();
        mark.pos       = m_lexer.mark();
        mark.token     = m_token        == null ? null : m_token       .clone();
        mark.putBack   = m_tokenPutBack == null ? null : m_tokenPutBack.clone();
        mark.lastMatch = m_tokenPrev    == null ? null : m_tokenPrev   .clone();
        mark.doc       = m_doc;
        return mark;
    }

    protected void restore(Mark mark) {
        // A nesting-limit or listener abort ends this parse, including after speculative rewind.
        // Token backtracking must not re-enable recovery from an exhausted parser budget.
        m_lexer.restore(mark.pos);
        m_token        = mark.token;
        m_tokenPutBack = mark.putBack;
        m_tokenPrev    = mark.lastMatch;
        m_doc          = mark.doc;
    }

    /**
     * Look for a token that matches the specified ID. The behavior of what to do if there is no
     * match is based on the "required" flag.
     *
     * @param id        the id of the token to match
     * @param required  true if the token is required
     *
     * @return the next token if it matches, or null iff required is false and the token does not
     *         match
     */
    protected Token match(Token.Id id, boolean required) {
        return required ? expect(id) : match(id);
    }

    /**
     * If the current token in the token stream matches the specified identity,
     * then return the current token and advance to the next; if the current
     * token does not match, then do not advance and return null.
     *
     * @param id  the identity of the token being looked for
     *
     * @return a token with the specified id, or null if the id did not match
     */
    protected Token match(Token.Id id) {
        Token token = peek();
        if (token.getId() == id) {
            return current();
        }

        if (token.getId() == Id.IDENTIFIER && id.ContextSensitive && token.getValue().equals(id.TEXT)) {
            // advance to the next token
            next();

            // return the previously "current" token
            m_tokenPrev = token = token.convertToKeyword();
            return token;
        }

        token = token.peel(id, m_source);
        if (token != null) {
            m_tokenPrev = token;
        }
        return token;
    }

    /**
     * Helper to match either a VAR or VAL context-sensitive token.
     *
     * @return a token that is either VAR or VAL, or null if neither is the next token
     */
    protected Token matchVarOrVal() {
        Token token = match(Id.VAR);
        if (token != null) {
            return token;
        }
        return match(Id.VAL);
    }

    /**
     * Look for a token that is either an identifier or the "_" token.
     *
     * @return a token that is either an identifier or the "_" token, or null if neither is the next
     *         token
     */
    protected Token matchNameOrAny() {
        Token token = match(Id.ANY);
        if (token == null) {
            token = match(Id.IDENTIFIER);
        }
        return token;
    }

    /**
     * Return the most recently matched token.
     *
     * @return the token most recently returned from the match method
     */
    protected Token prev() {
        return m_tokenPrev;
    }

    /**
     * If the current token in the token stream matches the specified identity,
     * then return the current token and advance to the next; otherwise log a
     * "token expected" error.
     *
     * @param id  the identity of the token being looked for
     *
     * @return a token with the specified id
     */
    protected Token expect(Token.Id id) {
        final Token token = match(id);
        if (token != null) {
            return token;
        }

        long lPos = m_tokenPrev == null ? m_token.getEndPosition() : m_tokenPrev.getEndPosition();
        if (id == Id.SEMICOLON) {
            log(Severity.ERROR, MISSING_SEMICOLON, lPos, lPos);
            throw new CompilerException("semicolon is missing");
        }

        log(Severity.ERROR, EXPECTED_TOKEN, lPos, lPos, id, m_token.getId());

        throw new CompilerException("expected token: " + id + " (found: " + m_token.getId() + ")");
    }

    /**
     * Require a token that is either an identifier or the "_" token.
     *
     * @return a token that is either an identifier or the "_" token
     */
    protected Token expectNameOrAny() {
        Token token = match(Id.ANY);
        if (token == null) {
            token = expect(Id.IDENTIFIER);
        }
        return token;
    }

    /**
     * @return true if the token stream is exhausted
     */
    protected boolean eof() {
        return !(m_lexer.hasNext() || notEof(m_token) || notEof(m_tokenPutBack));
    }

    private boolean notEof(Token token) {
        return token != null
            && !(token.getStartPosition() == token.getEndPosition() && token.getId() == Id.R_CURLY);
    }

    /**
     * Take whatever the most recent documentation comment is.
     *
     * @return a token containing the most recently encountered documentation, or null
     */
    protected Token takeDoc() {
        Token doc = m_doc;
        m_doc = null;
        return doc;
    }

    /**
     * Log an error.
     *
     * @param severity
     * @param sCode
     * @param lPosStart
     * @param lPosEnd
     * @param aoParam
     */
    protected void log(Severity severity, String sCode, long lPosStart, long lPosEnd, Object... aoParam) {
        f_errs.get().log(severity, sCode, in(m_source, lPosStart, lPosEnd), aoParam);
        if (f_errs.get().isAbortDesired()) {
            m_fAvoidRecovery = true;
            throw new CompilerException("error list is full: " + f_errs.get());
        }
    }

    /**
     * Count one level of nested parsing, to be released when the returned handle is closed:
     *
     * <pre><code>
     * try (var ignore = nest()) {
     *     ...
     * }
     * </code></pre>
     *
     * The parser is a recursive descent, and a level of nesting in the source costs a dozen or so
     * Java frames. Without a limit, sufficiently nested source exhausts the thread's stack, and a
     * StackOverflowError is not something a caller can be asked to handle: it escapes the compiler
     * and reaches whatever embeds it. Counting the levels turns that into an ordinary error with a
     * source position.
     *
     * The count is shared by every construct that nests, because they nest through each other -
     * a type inside an expression inside a statement - so one budget bounds the descent no matter
     * how the source alternates between them. It counts levels of parsing rather than levels of
     * source: one construct can pass more than one guard on its way down, so the limit is a bound
     * on the descent, not a promise about how many brackets the source may contain.
     *
     * @return a handle that releases the level when closed
     *
     * @throws CompilerException if the source is nested deeper than {@link #MAX_NESTING_DEPTH}
     */
    private Nesting nest() {
        if (m_cNesting >= MAX_NESTING_DEPTH) {
            m_fAvoidRecovery = true;
            Token token = peek();
            log(Severity.ERROR, NESTING_TOO_DEEP, token.getStartPosition(), token.getEndPosition(),
                    MAX_NESTING_DEPTH);
            throw new CompilerException("nested deeper than " + MAX_NESTING_DEPTH);
        }
        ++m_cNesting;
        return f_nesting;
    }

    /**
     * The handle returned by {@link #nest()}. There is one instance per parser, because the count
     * it releases is a single depth, not a per-level object.
     */
    private class Nesting
            implements AutoCloseable {
        @Override
        public void close() {
            --m_cNesting;
        }
    }

    /**
     * Report to the given listener until the returned scope is closed.
     *
     * @param errs  the listener to report to for the duration of the scope
     */
    private Reporting.Scope reportingTo(ErrorListener errs) {
        return f_errs.to(errs);
    }

    /**
     * Begin a speculative parse: an attempt whose tokens and whose diagnostics both count only if
     * it is kept.
     *
     * <p>An attempt is a {@link ErrorListener#branch}: keeping it merges what it had to say,
     * warnings included, since a kept attempt is the real parse and nothing re-reads its tokens;
     * dropping it drops the lot, as a branch does everywhere in the compiler.
     *
     * @return a scope that restores tokens and discards diagnostics unless the attempt is kept
     */
    public Attempt attempt() {
        return new Attempt();
    }

    /**
     * The scope opened by {@link #attempt()}.
     */
    public final class Attempt
            implements AutoCloseable, ErrorListener {
        /**
         * Save the token position and install a diagnostic branch until this attempt is closed.
         */
        public Attempt() {
            // read the destination before moving it: the branch buffers into whatever this parser
            // was reporting to when the attempt began
            f_branch = f_errs.get().branch(null);
            f_scope  = f_errs.to(this);
            f_mark   = mark();
            ++m_cSpeculating;
        }

        @Override
        public void log(ErrorInfo err) {
            f_branch.log(err);

            // an attempt that has gone wrong has answered; abandoning it here is what stops the
            // parser from trying to recover inside a guess
            if (err.getSeverity().isAtLeast(Severity.ERROR)) {
                m_fKeep = false;
                throw new CompilerException("err=" + err);
            }
        }

        @Override
        public boolean isAbortDesired() {
            return f_branch.isAbortDesired();
        }

        @Override
        public boolean hasSeriousErrors() {
            return f_branch.hasSeriousErrors();
        }

        @Override
        public boolean hasError(String sCode) {
            return f_branch.hasError(sCode);
        }

        /**
         * @return true iff nothing serious has been reported against this attempt
         */
        public boolean isClean() {
            return !f_branch.hasSeriousErrors();
        }

        /**
         * Keep what this attempt parsed, and with it whatever it had to say.
         */
        public void keep() {
            m_fKeep = true;
        }

        @Override
        public void close() {
            assert f_errs.get() == this;
            f_scope.close();
            --m_cSpeculating;

            if (m_fKeep) {
                assert isClean();
                f_branch.merge();
            } else {
                // the attempt did not happen: its tokens are put back and its branch is dropped
                restore(f_mark);
            }
        }

        private final ErrorListener   f_branch;
        private final Reporting.Scope f_scope;
        private final Mark            f_mark;
        private boolean               m_fKeep;
    }

    /**
     * @return true iff it's ok to try to recover from a parsing error
     */
    protected boolean recoverable() {
        return !eof() && !m_fAvoidRecovery && m_cSpeculating == 0;
    }

    // ----- Object methods ------------------------------------------------------------------------

    @Override
    public String toString() {
        StringBuilder sb = new StringBuilder();

        Source source = m_source;
        sb.append(source.getSimpleFileName());

        Token token = peek();
        if (token == null) {
            sb.append(' ')
              .append(source.getLine() + 1)
              .append(':')
              .append(source.getOffset() + 1);
        } else {
            sb.append(' ')
              .append(Source.calculateLine(token.getStartPosition()) + 1)
              .append(':')
              .append(Source.calculateOffset(token.getStartPosition()) + 1)
              .append(' ')
              .append(token);
        }

        return sb.toString();
    }

    // ----- constants -----------------------------------------------------------------------------

    /**
     * Unknown fatal error.
     */
    public static final String FATAL_ERROR       = "PARSER-01";
    /**
     * Unexpected End-Of-File (token exhaustion).
     */
    public static final String UNEXPECTED_EOF    = "PARSER-02";
    /**
     * Expected a particular token.
     */
    public static final String EXPECTED_TOKEN    = "PARSER-03";
    /**
     * Bad version value.
     */
    public static final String BAD_VERSION       = "PARSER-04";
    /**
     * Bad hex value.
     */
    public static final String BAD_HEX_LITERAL   = "PARSER-05";
    /**
     * Unsupported custom literal type: {0}.
     */
    public static final String BAD_CUSTOM        = "PARSER-06";
    /**
     * Cannot have module or package in a method.
     */
    public static final String NO_TOP_LEVEL      = "PARSER-07";
    /**
     * Multiple assignment list required.
     */
    public static final String NOT_MULTI_ASN     = "PARSER-08";
    /**
     * Empty statement is illegal.
     */
    public static final String NO_EMPTY_STMT     = "PARSER-09";
    /**
     * Child type cannot be specified as non-narrowing.
     */
    public static final String NONNARROW_CHILD   = "PARSER-10";
    /**
     * Child type cannot have an access specifier (\"{0}\").
     */
    public static final String NO_CHILD_ACCESS   = "PARSER-11";
    /**
     * Case statement required first in a switch.
     */
    public static final String MISSING_CASE      = "PARSER-12";
    /**
     * All array dimensions need to be blank or '?', or all need to be expressions; no mixing and
     * matching.
     */
    public static final String ALL_OR_NO_DIMS    = "PARSER-15";
    /**
     * Expected an End-Of-File (nothing else allowed to be here).
     */
    public static final String EXPECTED_EOF      = "PARSER-16";
    /**
     * Expected to find a type declaration.
     */
    public static final String NO_TYPE_FOUND     = "PARSER-17";
    /**
     * Statements not allowed outside of module declaration.
     */
    public static final String MODULE_NOT_ROOT   = "PARSER-18";
    /**
     * Modifier (like "static" or "public") is repeated.
     */
    public static final String REPEAT_MODIFIER   = "PARSER-19";
    /**
     * Modifiers conflict (like "private" and "public").
     */
    public static final String MODIFIER_CONFLICT = "PARSER-20";
    /**
     * Default switch branch is repeated.
     */
    public static final String REPEAT_DEFAULT    = "PARSER-21";
    /**
     * Expression cannot be assigned to.
     */
    public static final String NOT_ASSIGNABLE    = "PARSER-22";
    /**
     * Unexpected token following expression in template: {0}.
     */
    public static final String TEMPLATE_EXTRA    = "PARSER-23";
    /**
     * Invalid path: {0}.
     */
    public static final String INVALID_PATH      = "PARSER-24";
    /**
     * Incompatible chained equality operators: Cannot mix \"==\" and \"!=\".
     */
    public static final String BAD_CHAINED_EQ    = "PARSER-25";
    /**
     * Incompatible chained ordering operators: Cannot mix {@code <}/{@code <=} and
     * {@code >}/{@code >=}.
     */
    public static final String BAD_CHAINED_CMP   = "PARSER-26";
    /**
     * Unexpected keyword {0} indicates an extended type; use parenthesis around the type to enable
     * the extended type syntax.
     */
    public static final String EXT_TYPE_SYNTAX   = "PARSER-27";
    /**
     * Assertion used as an expression must not specify an assertion condition.
     */
    public static final String ASSERT_EXPR_COND  = "PARSER-28";
    /**
     * Semicolon is missing.
     */
    public static final String MISSING_SEMICOLON = "PARSER-29";
    /**
     * An explicit partial-analysis cursor marks an unfinished expression.
     */
    public static final String INCOMPLETE_EXPRESSION = "PARSER-31";

    /**
     * Nesting is too deep.
     */
    public static final String NESTING_TOO_DEEP  = "PARSER-30";

    /**
     * The deepest nesting the parser will descend into. Chosen well below the level at which the
     * recursive descent exhausts a default thread stack, and far above anything that occurs in
     * readable source.
     */
    public static final int MAX_NESTING_DEPTH = 256;

    // ----- data members --------------------------------------------------------------------------

    /**
     * Reserved value that cannot be produced by Source.getPosition().
     */
    private static final long NO_CURSOR = -1;

    /**
     * The Source to parse.
     */
    private final Source m_source;

    /**
     * The current nesting depth; see {@link #nest()}.
     */
    private int m_cNesting;

    /**
     * The handle handed out by {@link #nest()}.
     */
    private final Nesting f_nesting = new Nesting();

    /**
     * The ErrorListener to report errors to.
     */
    // where this parser's diagnostics go: the listener it was handed, or - for as long as a scope
    // or an Attempt is open - somewhere else
    private final Reporting f_errs;

    /**
     * The lexical analyzer.
     */
    private final Lexer m_lexer;

    /**
     * Whether trailing incomplete expression statements may be retained for partial analysis.
     */
    private final boolean f_partialAnalysis;

    /**
     * Explicit cursor, or NO_CURSOR for ordinary parsing and trailing-EOF partial analysis.
     */
    private final long f_cursor;

    /**
     * The "put back" token.
     */
    private Token m_tokenPutBack;

    /**
     * The previous token (often the most recently matched token).
     */
    private Token m_tokenPrev;

    /**
     * The current token.
     */
    private Token m_token;

    /**
     * The most recent doc comment.
     */
    private Token m_doc;

    /**
     * The top-most (outermost) type declaration of the compilation unit, such
     * as a module.
     */
    private StatementBlock m_root;

    /**
     * True once parsing has occurred.
     */
    private boolean m_fDone;

    /**
     * Disable parsing recovery.
     */
    private boolean m_fAvoidRecovery;

    /**
     * Object supporting unpredictable amount of look-ahead.
     */
    // how many speculative attempts are open. Recovery is for the real parse: inside an attempt a
    // syntax error is an answer, so there is nothing to recover from
    private int m_cSpeculating;
}
