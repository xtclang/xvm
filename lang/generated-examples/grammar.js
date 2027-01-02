/**
 * Tree-sitter grammar for Ecstasy
 * Generated from XTC language model
 */

module.exports = grammar({
    name: 'xtc',

    // Note: doc_comment is NOT in extras - it's an explicit optional prefix to declarations.
    // This prevents tree-sitter's GLR parser from misidentifying keywords after doc comments.
    // Only whitespace and non-doc comments are extras (can appear anywhere).
    extras: $ => [
        // Listed FIRST so the external scanner is consulted before `/\s/`
        // for newlines. The scanner consumes `\n` (always) plus any
        // following `   |` continuation marker when inside an interpolation
        // expression -- preventing the `|` from being lexed as a bitwise-OR
        // operator inside multi-line interpolation expressions.
        $._multiline_continuation,
        /\s/,
        $.line_comment,
        $.block_comment,
    ],

    // External scanner tokens for template strings.
    // DESIGN: Separate tokens for single-line vs multiline templates.
    // The scanner is STATELESS - it uses valid_symbols to know which type.
    // Order must match TokenType enum in ScannerSpec.kt
    externals: $ => [
        // Single-line template ($"...") tokens
        $._singleline_content,       // Content in $"..." template
        $._singleline_expr_start,    // { in $"..." template
        $._singleline_end,           // " end of template

        // Multiline template ($|...|) tokens
        $._multiline_content,        // Content in $|...| template
        $._multiline_expr_start,     // { in $|...| template
        $._multiline_end,            // End (no | continuation)

        // Shared token
        $._template_expr_end,        // } end of expression (both types)

        // Statement block tokens for {{...}} patterns
        // These consume entire blocks including nested braces and | continuations
        $._multiline_stmt_block,     // {{...}} in multiline template
        $._singleline_stmt_block,    // {{...}} in single-line template

        // TODO freeform text AFTER 'TODO' keyword: consumes " message text" to EOL
        // The 'TODO' keyword is matched by tree-sitter's internal lexer.
        // This external token matches the text that follows (space + message).
        $._todo_freeform_text,

        // TODO freeform text that stops at ';' (for expression context)
        // Used in switch expressions where the ';' is required as terminator.
        // If no ';' before EOL, this token fails (forcing switch_statement interpretation).
        $._todo_freeform_until_semi,

        // Single `>` used as type-argument / type-parameter / angle-bracket-type-list
        // closer. The point of routing this through the external scanner is to
        // break tree-sitter's greedy `>>` tokenization in nested type contexts
        // like `Function<<Int, String>, <Int>>`. Outside type position this token
        // is not requested, so `>>`/`>=`/`>>=`/etc. keep their normal tokenization.
        $._type_gt,

        // Newline + optional `   |` multiline-template continuation marker
        // consumed by the external scanner; declared in extras above so the
        // parser silently skips it.
        $._multiline_continuation,

        // Opening `(` of a tuple_assignment statement, peeked-and-confirmed
        // by the external scanner. The scanner looks past the matching `)`
        // for `=` (and not `==`/`=>`) before any `;` / `{` / `}` / EOF,
        // requires at least one `,` at depth 1, and only fires at statement
        // start (where this token is in valid_symbols). This forces the LR
        // parser to commit to tuple_assignment at the `(` shift, even when
        // the tuple's content shape would otherwise admit a `tuple_type` /
        // variable_declaration interpretation -- e.g.
        // `(i1, Int i2) = testMultiReturns(0);` (callTests.x line 20).
        // If the lookahead doesn't match, the scanner returns false and the
        // internal lexer produces a normal `(` token unchanged.
        $._tuple_assign_lparen,
    ],

    // Conflicts that require GLR parsing for disambiguation.
    // Tree-sitter can resolve many conflicts automatically via precedence.
    // Only conflicts that tree-sitter cannot resolve are declared here.
    // Reduced from 133 to 49 necessary conflicts (2026-01-30).
    conflicts: $ => [
        // Expression vs type ambiguities
        [$.binary_expression, $.unary_expression, $.call_expression, $.async_call_expression],
        [$.binary_expression, $.call_expression, $.async_call_expression],
        // Self-conflict in binary_expression: the `<<` / `>>` / `>>>` shift
        // operators are emitted as `seq('<', token.immediate('<'))` etc. so
        // the lexer never produces a multi-char shift token (this unblocks
        // nested type-argument lists like `Function<<Int, String>, <Int>>`
        // on the LHS of declarations). The cost is that, at state
        // `_expression • >`, the parser cannot tell from a single lookahead
        // whether the `>` opens a precedence-9 comparison, a precedence-10
        // range continuation (`..`), or a precedence-11 shift -- they all
        // start with the same `>` terminal. GLR forks at this state and the
        // unmatched alternatives die naturally on the second char.
        [$.binary_expression],
        [$.list_literal, $.map_literal],
        [$.array_type, $.conditional_type],
        [$.nullable_type, $.conditional_type],
        [$.type_name, $.qualified_type_name],
        [$._expression, $.qualified_type_name],
        [$._expression, $.type_name, $.qualified_type_name],
        // `(a` begins a parenthesized expression or tuple, a typed lambda parameter's type, or an
        // untyped lambda's parameter, which may be named `val` or `var`; the `->` after the `)`
        // tells them apart. The tuple and pattern conflicts below add the lambda parameter too.
        [$._expression, $.lambda_parameter_name],
        [$._expression, $._identifier_or_context_keyword],
        [$._expression, $._identifier_or_context_keyword, $.type_name, $.qualified_type_name],
        // Contextual declaration keywords can also name variables. Keep both
        // readings until the enclosing syntax distinguishes a type from a value.
        [$._expression, $.keyword_type],
        [$.non_null_type, $.conditional_type],
        // `protected Foo` as an access-qualified type vs `protected` as a
        // declaration modifier followed by a type — GLR forks, and
        // access_qualified_type's prec.dynamic(-1) drops the type reading
        // whenever the declaration reading also succeeds.
        [$.type_expression, $.access_qualified_type],

        // Declaration keyword conflicts
        [$.module_declaration, $.keyword_type],
        [$.package_declaration, $.keyword_type],
        [$.annotation_declaration, $.keyword_type],
        [$.conditional_declaration, $._expression],

        // Pattern matching conflicts
        [$.pattern_element, $._expression],
        [$.pattern_element, $._expression, $.lambda_parameter_name],
        [$.pattern_element, $.parenthesized_expression],

        // New expression conflicts
        [$.unary_expression, $.member_expression, $.new_expression],
        [$.assignment_expression, $.member_expression, $.new_expression],
        [$.binary_expression, $.member_expression, $.new_expression],

        // Throw expression conflicts
        [$.throw_expression, $.binary_expression],
        [$.throw_statement, $.throw_expression],

        // Variable/tuple declaration conflicts
        [$.variable_declaration, $._expression],
        [$.tuple_assignment_element, $._expression],

        // Type expression conflicts
        [$.type_expression, $.array_type],
        [$.tuple_type_element, $.parameter],
        [$.tuple_type_element, $.parenthesized_type],
        [$.tuple_type_element, $.parameter, $.conditional_tuple_element],
        // `_` in tuple positions can be parsed as wildcard in any of three
        // contexts (tuple_assignment_element, for-tuple destructure element,
        // or even an _expression — wildcard happens to be a primary
        // expression in pattern-matching contexts). Tree-sitter needs the
        // explicit GLR conflict to keep all interpretations alive until the
        // surrounding `=` / `:` / `;` tells it which container is in play.
        [$.tuple_assignment_element, $._for_tuple_destructure_element, $._expression],
        // Same shape with the typed binding form: `(Type x, ...)` in a
        // for-loop position is ambiguous against tuple_type_element /
        // parameter / tuple_assignment_element until the closing `)` and
        // following `:`/`=` disambiguate.
        [$.tuple_type_element, $.parameter, $.tuple_assignment_element, $._for_tuple_destructure_element],
        // 2-way conflict needed when annotations precede the type (e.g.
        // `(@Future Int v1, @Future Int v2) = ...` — multi-return assignment).
        // The 3-way variant above is not sufficient because some LR states
        // see only `parameter` and `tuple_assignment_element` as candidates.
        [$.parameter, $.tuple_assignment_element],
        // In `for ((identifier, ...))`, retain tuple assignment, foreach target,
        // expression, and type interpretations until `:` / `=` disambiguates.
        [$.tuple_assignment_element, $._for_tuple_destructure_element, $._expression, $._identifier_or_context_keyword, $.type_name, $.qualified_type_name],
        [$.tuple_assignment_element, $._for_tuple_destructure_element, $._expression, $.lambda_parameter_name],

        // Conditional tuple conflicts
        [$.conditional_tuple_element, $._expression],
        [$.conditional_tuple_element, $._expression, $._identifier_or_context_keyword, $.type_name, $.qualified_type_name],
        [$.conditional_tuple_element, $._expression, $.lambda_parameter_name],

        // Conditional type conflicts
        [$.conditional_type, $.function_type],
        [$.conditional_type, $.named_function_type],
        [$._incorporated_mixin, $.conditional_type],

        // Type system conflicts
        [$._non_bi_type, $.generic_type],
        [$.named_argument, $._expression],
        [$.switch_variable_declaration, $._expression],

        // Else expression conflicts
        [$.else_expression, $.throw_expression],
        [$.case_pattern, $.else_expression],

        // Statement/expression conflicts
        [$.statement_expression, $._statement],

        // Arguments/tuple type conflicts
        [$.tuple_type, $.arguments],
        [$.tuple_type_element, $.arguments],
        [$.parenthesized_type, $.arguments],
        [$.parenthesized_type, $.tuple_type_element, $.arguments],

        // Array type literal conflicts
        [$._non_bi_type, $.array_type_literal],
        [$._non_bi_type, $._expression],
        [$._non_bi_type, $._expression, $.array_type_literal],
    ],

    word: $ => $.identifier,

    rules: {
        // Source file
        source_file: $ => repeat($._definition),

        // Definitions
        _definition: $ => choice(
            $.module_declaration,
            $.package_declaration,
            $.import_statement,
            $.class_declaration,
            $.interface_declaration,
            $.mixin_declaration,
            $.service_declaration,
            $.const_declaration,
            $.enum_declaration,
            $.typedef_declaration,
            $.annotation_declaration,
        ),

        // Module declaration
        // Note: doc_comment is optional prefix, not in extras, to avoid keyword recognition issues
        // Modules can have delegates clause: module json.xtclang.org delegates TextFormat(Schema.DEFAULT) { ... }
        // prec.right: a `(` after the name starts the parameters, not the next member of an enclosing module
        module_declaration: $ => prec.right(seq(
            optional($.doc_comment),
            repeat($.annotation),
            'module',
            field('name', $.qualified_name),
            optional($.constructor_parameters),
            // The type compositions a module can have (the reference parser uses the same parseCompositions()
            // as for classes), e.g. `module PeopleTest incorporates TerminalApp.Mixin("People DB Test") {`.
            // Not `extends`: a module cannot extend a class, and with the optional body `extends T (` is ambiguous.
            repeat(choice($.implements_clause, $.incorporates_clause, $.delegates_clause)),
            optional(field('body', $.module_body)),
        )),

        // Module body can contain definitions and also properties/methods at module level
        // Example: @Inject Console console; at module level
        // Also accepts property_getter_declaration so short-form getters parse outside class bodies:
        //   Int val2.get() = 43;
        module_body: $ => seq('{', repeat(choice($._definition, $.property_declaration, $.method_declaration, $.property_getter_declaration)), '}'),

        // Package declaration
        // Note: Package must end with either a body { } or semicolon ;
        // This resolves the ambiguity between inline import_spec and standalone import_statement
        // Examples: "package foo;" or "package foo { }" or "package foo import bar.baz;"
        package_declaration: $ => seq(
            optional($.doc_comment),
            repeat($.annotation),
            'package',
            field('name', $.identifier),
            optional($.import_spec),
            choice(field('body', $.package_body), ';'),
        ),

        // Package body can contain definitions and also top-level properties/methods
        // Example: package http { static Boolean validExtension(String s) { ... } }
        // Mirrors module_body: short-form property getters are valid here too.
        package_body: $ => seq('{', repeat(choice($._definition, $.property_declaration, $.method_declaration, $.property_getter_declaration)), '}'),

        // Import
        // Supports: import foo.bar.Baz; or import foo.bar.Baz as Alias; or import foo.bar.*;
        // Star import uses token.immediate('.*') to avoid conflict with qualified_name
        // Note: optional doc_comment allows file-level documentation before imports
        // (e.g., /** The Runner singleton. */ import Scanner.CmdInfo; static service Runner {...})
        import_statement: $ => seq(
            optional($.doc_comment),
            'import',
            field('path', $.qualified_name),
            optional(choice(
                token.immediate('.*'),   // Star import: import pkg.* (no space before .*)
                seq('as', field('alias', $.identifier)), // Alias: import pkg.Type as Alias
            )),
            ';',
        ),

        // Package-import spec, optionally with a resource-provider clause:
        //   package foo import bar.Baz;
        //   package foo import bar.Baz inject(Int n, String _) using ProviderType;
        // The `inject(parameters)` clause declares the formal parameters the
        // resource provider must supply; `using <ProviderType>` names the provider
        // class. Both clauses are optional; either may appear without the other.
        import_spec: $ => seq(
            'import',
            $.qualified_name,
            optional(seq('inject', $.parameters)),
            optional(seq('using', $.qualified_name)),
        ),

        // Class declaration
        // Note: XTC allows multiple implements clauses, e.g.:
        //   class Foo implements A implements B implements C
        // Also allows annotations to appear after static: protected static @Abstract class
        // The extends/implements/incorporates clauses can appear in any order
        // Classes can end with either a body { } or semicolon ; (for simple extension classes)
        class_declaration: $ => seq(
            optional($.doc_comment),
            repeat($.annotation),
            optional(seq($.visibility_modifier, repeat($.annotation))),
            optional(seq('static', repeat($.annotation))),
            optional('abstract'),
            'class',
            field('name', $.type_name),
            optional(field('type_params', $.type_parameters)),
            optional($.constructor_parameters),
            repeat(choice($.extends_clause_with_args, $.implements_clause, $.incorporates_clause, $.delegates_clause)),
            choice(field('body', $.class_body), ';'),
        ),

        // Similar declarations
        // Interfaces can end with either a body { } or semicolon ;
        interface_declaration: $ => seq(
            optional($.doc_comment),
            repeat($.annotation),
            optional($.visibility_modifier),
            optional('static'),
            'interface',
            field('name', $.type_name),
            optional(field('type_params', $.type_parameters)),
            repeat($.extends_clause),
            choice(field('body', $.class_body), ';'),
        ),

        // Mixin can end with body or semicolon (for simple mixins)
        mixin_declaration: $ => seq(
            optional($.doc_comment),
            repeat($.annotation),
            optional($.visibility_modifier),
            optional('static'),
            'mixin',
            field('name', $.type_name),
            optional(field('type_params', $.type_parameters)),
            optional($.constructor_parameters),
            repeat(choice($.into_clause, $.extends_clause_with_args, $.implements_clause, $.incorporates_clause, $.delegates_clause)),
            choice(field('body', $.class_body), ';'),
        ),

        // Service can end with body or semicolon
        // Supports static service: static service Runner { ... }
        service_declaration: $ => seq(
            optional($.doc_comment),
            repeat($.annotation),
            optional($.visibility_modifier),
            optional(seq('static', repeat($.annotation))),
            'service',
            field('name', $.type_name),
            optional(field('type_params', $.type_parameters)),
            optional($.constructor_parameters),
            repeat(choice($.extends_clause_with_args, $.implements_clause, $.incorporates_clause, $.delegates_clause)),
            choice(field('body', $.class_body), ';'),
        ),

        // Const declaration allows annotations to appear after static: static @Abstract const
        const_declaration: $ => seq(
            optional($.doc_comment),
            repeat($.annotation),
            optional($.visibility_modifier),
            optional(seq('static', repeat($.annotation))),
            'const',
            field('name', $.type_name),
            optional(field('type_params', $.type_parameters)),
            optional($.constructor_parameters),
            repeat(choice($.extends_clause_with_args, $.implements_clause, $.incorporates_clause, $.delegates_clause, $.default_clause)),
            choice(field('body', $.class_body), ';'),
        ),

        enum_declaration: $ => seq(
            optional($.doc_comment),
            repeat($.annotation),
            optional($.visibility_modifier),
            'enum',
            field('name', $.type_name),
            optional(field('type_params', $.type_parameters)),
            optional($.constructor_parameters),
            optional($.enum_default_clause),
            repeat($.implements_clause),
            repeat($.incorporates_clause),
            field('body', $.enum_body),
        ),

        constructor_parameters: $ => $.parameters,
        enum_default_clause: $ => seq('default', $.arguments),
        // Default clause for const types: default(value)
        default_clause: $ => seq('default', $.arguments),

        // Typedef: typedef Type as Name;
        typedef_declaration: $ => seq(
            optional($.doc_comment),
            repeat($.annotation),
            optional($.visibility_modifier),
            'typedef',
            field('type', $.type_expression),
            'as',
            field('name', $.identifier),
            ';',
        ),

        // Annotation declaration: annotation Name into TargetType implements Interface { ... }
        // XTC annotations are similar to mixins but use 'annotation' keyword and 'into' clause
        // Supports static annotation: static annotation Dedup into DBProcessor {}
        annotation_declaration: $ => seq(
            optional($.doc_comment),
            repeat($.annotation),
            optional($.visibility_modifier),
            optional('static'),
            'annotation',
            field('name', $.type_name),
            optional(field('type_params', $.type_parameters)),
            optional($.constructor_parameters),
            repeat(choice($.into_clause, $.extends_clause, $.implements_clause, $.incorporates_clause, $.delegates_clause)),
            choice(field('body', $.class_body), ';'),
        ),

        // Class body
        class_body: $ => seq('{', repeat($._class_member), '}'),

        enum_body: $ => seq(
            '{',
            optional($.enum_values),
            optional(seq(';', repeat($._class_member))),
            '}',
        ),

        enum_values: $ => seq($.enum_value, repeat(seq(',', $.enum_value)), optional(',')),

        // Enum values can have doc comments, type arguments, regular arguments, and/or a body
        // Example: Colon<Object>(":") or EnumName<Type>(arg1, arg2) { body }
        enum_value: $ => seq(
            optional($.doc_comment),
            field('name', $.identifier),
            optional($.type_arguments),
            optional(field('arguments', $.arguments)),
            optional(field('body', $.enum_value_body)),
        ),

        enum_value_body: $ => seq('{', repeat($._class_member), '}'),

        // Class members
        // Includes import_statement for imports inside type bodies (e.g., interface { import foo.bar; })
        // Also includes standalone doc_comment to allow orphaned doc comments (e.g., doc for commented-out code)
        // The standalone doc_comment has lower precedence (-1) so declarations are preferred when possible
        _class_member: $ => choice(
            $.property_declaration,
            $.method_declaration,
            $.property_getter_declaration,
            $.constructor_declaration,
            $.assert_block,
            $.import_statement,
            $.class_declaration,
            $.interface_declaration,
            $.const_declaration,
            $.enum_declaration,
            $.typedef_declaration,
            $.mixin_declaration,
            $.service_declaration,
            $.annotation_declaration,
            prec(-1, $.doc_comment),  // Allow orphaned doc comments (for commented-out code)
        ),

        // Property declaration supports annotations before and/or after visibility
        // e.g., @Override public Int x; OR public/protected @Unassigned Key key;
        // Properties can have: simple value (;), initializer (= expr;), or a body with accessors ({ ... })
        // Properties with body can also have a default value: status { set(x) {...} } = Initial;
        // Also supports named function type properties: function Type propName(ParamTypes);
        // Modifiers can appear in either order: "static protected" or "protected static"
        property_declaration: $ => choice(
            // Named function type form: function ReturnType propName(ParamTypes);
            // The property name is embedded in the function type syntax
            seq(
                optional($.doc_comment),
                repeat($.annotation),
                optional(choice(
                    seq($.visibility_modifier, repeat($.annotation), optional(seq('static', repeat($.annotation)))),
                    seq('static', repeat($.annotation), optional(seq($.visibility_modifier, repeat($.annotation)))),
                )),
                field('type', $.named_function_type),
                choice(
                    seq(optional(seq('=', field('value', $._expression))), ';'),
                    seq(field('body', $.property_body), optional(seq('=', $._expression, ';'))),
                ),
            ),
            // Regular form: Type propName = value;
            seq(
                optional($.doc_comment),
                repeat($.annotation),
                optional(choice(
                    seq($.visibility_modifier, repeat($.annotation), optional(seq('static', repeat($.annotation)))),
                    seq('static', repeat($.annotation), optional(seq($.visibility_modifier, repeat($.annotation)))),
                )),
                field('type', $.type_expression),
                field('name', $.identifier),
                choice(
                    seq(optional(seq('=', field('value', $._expression))), ';'),
                    seq(field('body', $.property_body), optional(seq('=', $._expression, ';'))),
                ),
            ),
        ),

        // Property body: { getter/setter methods, nested classes, etc. }
        // This is similar to a class body but for properties
        property_body: $ => seq('{', repeat($._class_member), '}'),

        // Modifiers can appear in either order: "static protected" or "protected static"
        method_declaration: $ => seq(
            optional($.doc_comment),
            repeat($.annotation),
            optional(choice(
                seq($.visibility_modifier, repeat($.annotation), optional(seq('static', repeat($.annotation)))),
                seq('static', repeat($.annotation), optional(seq($.visibility_modifier, repeat($.annotation)))),
            )),
            optional('abstract'),
            optional($.type_parameters),
            field('return_type', $.type_expression),
            field('name', $.identifier),
            optional($.type_parameters),
            field('parameters', $.parameters),
            // Expression body can be: = expr; or = TODO (no semicolon for bare TODO)
            // prec(3) for TODO freeform, prec(2) for bare TODO ensures proper precedence
            choice(
                field('body', $.block),
                prec(3, seq('=', 'TODO', $._todo_freeform_text)),  // = TODO freeform text (no ; needed)
                prec(2, seq('=', $.todo_expression)),  // = TODO or = TODO(expr) (no ; needed)
                seq('=', $._expression, ';'),
                ';',
            ),
        ),

        // Property accessor syntax: `Type propName.get() { ... }` or `Type propName.calc() = expr;`
        // Supports any accessor method name (get, set, calc, add, etc.)
        // Modifiers can appear in either order: "static protected" or "protected static"
        property_getter_declaration: $ => seq(
            optional($.doc_comment),
            repeat($.annotation),
            optional(choice(
                seq($.visibility_modifier, repeat($.annotation), optional(seq('static', repeat($.annotation)))),
                seq('static', repeat($.annotation), optional(seq($.visibility_modifier, repeat($.annotation)))),
            )),
            $.type_expression,
            $.identifier,
            '.',
            $.identifier,
            $.parameters,
            // A block body can be followed by the property's initial value, as in the reference
            // parser: `private Boolean[] hopsTls.get() { ... } = [];`
            choice(seq($.block, optional(seq('=', $._expression, ';'))), seq('=', $._expression, ';'), ';'),
        ),

        // Constructor can have optional finally block: construct(...) { } finally { }
        // prec.right prefers to attach 'finally' to current constructor rather than new declaration
        // Constructor can also be just a signature (ending with ;) in interfaces.
        // Short-form body `construct(...) = expr;` is allowed -- mirrors method/getter
        // short-form, used e.g. for `@Override construct(String s) = TODO();` to satisfy
        // a required constructor signature with a placeholder.
        constructor_declaration: $ => prec.right(seq(
            optional($.doc_comment),
            repeat($.annotation),
            optional($.visibility_modifier),
            choice('construct', 'finally'),
            field('parameters', $.parameters),
            choice(
                seq(field('body', $.block), optional(seq('finally', $.block))),
                seq('=', $._expression, ';'),
                ';',
            ),
        )),

        // Assert block (in const classes): `assert() { ... }`
        assert_block: $ => seq(
            'assert',
            $.parameters,
            $.block,
        ),

        // Clauses
        // Interfaces can extend multiple types: extends Part, Freezable
        extends_clause: $ => seq('extends', commaSep1($.type_expression)),
        // Extends with arguments names one or more types, as the reference parser takes them: extends B(1), D
        extends_clause_with_args: $ => seq('extends', commaSep1($._extended_type)),
        _extended_type: $ => seq($.type_expression, optional($.arguments)),
        implements_clause: $ => seq('implements', commaSep1($.type_expression)),
        // Incorporates names one or more mixins, as the reference parser takes them: incorporates M1, M2("x")
        // Each can be conditional: incorporates conditional Mixin<Type extends Constraint>
        // Uses $._non_bi_type after 'conditional' to avoid conflict with conditional_type in type_expression
        // prec.right: a '(' after the type is always its argument list, as in the reference parser; this
        // matters where nothing has to follow the clause, e.g. a module declaration without a body
        incorporates_clause: $ => seq('incorporates', commaSep1($._incorporated_mixin)),
        _incorporated_mixin: $ => choice(
            prec.right(seq('conditional', $._non_bi_type, optional($.arguments))),
            prec.right(seq($.type_expression, optional($.arguments))),
        ),
        // Delegates names one or more types, as the reference parser takes them: delegates A(a), B(b)
        // Each has the expression it delegates to: delegates Type(expr)
        delegates_clause: $ => seq('delegates', commaSep1($._delegated_type)),
        _delegated_type: $ => seq($.type_expression, '(', $._expression, ')'),
        into_clause: $ => seq('into', $.type_expression),

        // Type parameters
        type_parameters: $ => seq('<', commaSep1($.type_parameter), $._type_gt),
        type_parameter: $ => seq(field('name', $.identifier), optional(seq('extends', field('constraint', $.type_expression)))),

        // Parameters (with optional trailing comma)
        parameters: $ => seq('(', commaSep($.parameter), optional(','), ')'),
        // Parameters can be:
        // - Regular: Type name = default
        // - With annotations: @Desc("text") Type name = default
        // - Named function type: function ReturnType name(ParamTypes) = default
        //   The named function type form includes the name already
        parameter: $ => choice(
            seq(repeat($.annotation), field('type', $.named_function_type), optional(seq('=', field('default', $._expression)))),
            seq(repeat($.annotation), field('type', $.type_expression), field('name', $.identifier), optional(seq('=', field('default', $._expression)))),
        ),

        // Type expressions
        // Note: array_type uses prec.left to greedily consume [] after types
        // Includes 'void' as a special primitive type (lowercase)
        // Union (|), intersection (+), and difference (-) types have lowest precedence
        type_expression: $ => choice(
            $.union_type,
            $.intersection_type,
            $.difference_type,
            $._non_bi_type,
        ),

        // Binary type operations - union binds looser than intersection/difference
        union_type: $ => prec.left(1, seq($._non_bi_type, '|', $.type_expression)),
        intersection_type: $ => prec.left(2, seq($._non_bi_type, '+', $.type_expression)),
        difference_type: $ => prec.left(2, seq($._non_bi_type, '-', $.type_expression)),

        // Non-binary type expressions (no | or + or -)
        _non_bi_type: $ => choice(
            $.type_name,
            $.primitive_type,
            $.generic_type,
            $.member_type,
            $.array_type,
            $.nullable_type,
            $.non_null_type,
            $.conditional_type,
            $.function_type,
            $.tuple_type,
            $.immutable_type,
            $.access_qualified_type,
            $.parenthesized_type,
            $.keyword_type,
            $.qualified_keyword_type,
        ),

        primitive_type: $ => 'void',
        // Keyword types: used in .is(service), .is(struct Type), etc.
        // Simple form: .is(service), .is(struct)
        keyword_type: $ => choice('service', 'const', 'enum', 'module', 'package', 'class', 'struct', 'annotation'),
        // Qualified keyword type: struct Type, service Type - used in .is(struct SessionImpl)
        // prec(3) to bind tighter than non_null_type and array_type which have precedence 0
        qualified_keyword_type: $ => prec(3, seq(choice('struct', 'service', 'class', 'const', 'enum'), $.type_name)),
        // immutable can be standalone or with a type. prec.right makes it greedy.
        immutable_type: $ => prec.right(seq('immutable', optional($._non_bi_type))),
        // Access-qualified type: `protected TxManager<TestSchema>` — per BNF
        // ExtendedPrefixTypeExpression, the access modifier is a type prefix in
        // the same slot as `immutable` (TypeAccessModifier). Used in cast
        // contexts like `.as(protected Foo<K, V>)` / `.revealAs((protected Foo))`.
        // prec.dynamic(-1): when GLR keeps both the `visibility_modifier type name`
        // declaration reading and this type-prefix reading alive (e.g. `protected
        // Int x;`), prefer the declaration; in cast/argument contexts there is no
        // competing reading so this rule still wins.
        access_qualified_type: $ => prec.dynamic(-1, prec.right(seq($.visibility_modifier, $._non_bi_type))),
        // Parenthesized type may carry annotations on the inner type, e.g.
        // `(@AutoFreezable Freezable)? o = Null` -- the annotation applies
        // to `Freezable`, the parens scope it under the `?` nullable wrap.
        parenthesized_type: $ => seq('(', repeat($.annotation), $.type_expression, ')'),

        // Generic type: Map<Key> or Map!<Key> (non-null generic)
        // The ! must come before type arguments: Name!<Args>, not Name<Args>!
        // Generic type: Type<Args> or Type!(no auto-narrow)<Args>
        // Type with expression args: Iff("debug".defined) - for conditional types/annotations
        generic_type: $ => choice(
            seq($.type_name, optional(token.immediate('!')), $.type_arguments),
            seq($.type_name, $.arguments),  // Type(expr) for conditional types like Iff
        ),
        // Member type access: ONLY after generic types with type arguments
        // Used in typedef Type<Key>.Orderer as Orderer
        // Plain qualified names (a.b.c.d) use qualified_type_name instead
        // Examples:
        //   Map<K,V>.Entry → member_type(generic_type, Entry)
        //   Map<K,V>.Entry<X>.Inner → member_type(member_type(...), Inner)
        //   ecstasy.lang.src.Compiler → qualified_type_name (NOT member_type!)
        // The base must have type arguments - this prevents ambiguity with qualified names.
        // The with-type-arguments form is given higher precedence than `member_expression`
        // (whose prec is MAX_PRECEDENCE_PLUS_2) so that a value-position virtual-child type
        // literal like `Base<Int>.Child2<String>` is parsed as a single `member_type` rather
        // than `member_expression(Base<Int>, Child2)` followed by an unparseable `<String>;`.
        member_type: $ => choice(
            prec.left(18, seq(choice($.generic_type, $.member_type), '.', $.identifier, $.type_arguments)),
            prec.left(seq(choice($.generic_type, $.member_type), '.', $.identifier)),
        ),
        // Type arguments can include constraints: <Key, Value extends Shareable>
        // Can also include angle-bracket type lists for method signatures: Method<Target, <Params>, <Return>>
        // Can be empty: Class<> for wildcard/inferred type arguments
        type_arguments: $ => seq('<', commaSep($.type_argument), $._type_gt),
        type_argument: $ => choice(
            $.angle_bracket_type_list,
            seq($.type_expression, optional(seq('extends', $.type_expression))),
        ),
        // Angle bracket type list: <> or <Type> or <Type1, Type2> - used in method type signatures
        angle_bracket_type_list: $ => seq('<', commaSep($.type_expression), $._type_gt),
        // One `?` per dimension, as in the reference parser: `Int[]`, `Int[?]`, `Int[?,?]`
        array_type: $ => prec.left(seq($._non_bi_type, '[', optional($._array_dims), ']')),
        _array_dims: $ => seq('?', repeat(seq(',', '?'))),
        nullable_type: $ => prec.left(seq($._non_bi_type, '?')),
        // Non-null type modifier (no auto-narrowing): Type!
        non_null_type: $ => prec.left(seq($._non_bi_type, token.immediate('!'))),
        conditional_type: $ => seq('conditional', $._non_bi_type),
        // Function type: function ReturnType(ParamTypes) - parameters are just types, no names
        // Function type: function ReturnType(ParamTypes)
        function_type: $ => seq('function', optional('conditional'), $._non_bi_type, $.function_type_parameters),
        function_type_parameters: $ => seq('(', commaSep($.type_expression), ')'),
        // Named function type: function ReturnType name(ParamTypes) - used only in parameter context
        // The name appears between return type and parameters
        named_function_type: $ => seq('function', optional('conditional'), $._non_bi_type, $.identifier, $.function_type_parameters),
        // Tuple type can be unnamed (Type1, Type2) or named (Type1 name1, Type2 name2)
        // Trailing comma is allowed: (Type1 name1, Type2 name2,)
        tuple_type: $ => seq('(', commaSep($.tuple_type_element), optional(','), ')'),
        // Tuple type element can have union/intersection types: (Id id, IntLiteral|FPLiteral value)
        tuple_type_element: $ => seq($.type_expression, optional($.identifier)),

        // Statements
        block: $ => seq('{', repeat($._statement), '}'),

        _statement: $ => choice(
            $.block,
            $.labeled_statement,
            $.variable_declaration,
            $.tuple_assignment,
            $.if_statement,
            $.for_statement,
            $.while_statement,
            $.do_statement,
            $.switch_statement,
            $.try_statement,
            $.using_statement,
            $.return_statement,
            $.break_statement,
            $.continue_statement,
            $.assert_statement,
            $.throw_statement,
            $.construct_delegation,
            $.todo_statement,
            $.todo_freeform_statement,  // Assignment ending with TODO freeform (x = TODO text)
            $.expression_statement,
            // Local imports (inside method bodies)
            $.import_statement,
            // Local type declarations (inner classes, interfaces, services, etc.)
            $.class_declaration,
            $.interface_declaration,
            $.const_declaration,
            $.enum_declaration,
            $.mixin_declaration,
            $.annotation_declaration,
            $.service_declaration,
            // Local function declarations (functions defined inside method bodies)
            $.local_function_declaration,
            // Local property getter declarations: private @Lazy Type propName.accessor() { ... }
            $.local_property_getter_declaration,
            // Local typedef (type aliases inside method bodies)
            $.typedef_declaration,
        ),

        // Local function declaration: visibility, static, return type, name, params, body
        // Supports: private static (String, String) decode(Entry entry) { ... }
        // Also supports doc comments before local functions
        // Annotations can appear after visibility modifier: private @Foo Type fn()
        local_function_declaration: $ => seq(
            optional($.doc_comment),
            repeat($.annotation),
            optional(seq($.visibility_modifier, repeat($.annotation))),
            optional(seq('static', repeat($.annotation))),
            optional($.type_parameters),
            field('return_type', $.type_expression),
            field('name', $.identifier),
            field('parameters', $.parameters),
            choice(field('body', $.block), seq('=', $._expression, ';')),
        ),

        // Local property getter declaration: private @Lazy Service propName.calc() { ... }
        // Property accessor syntax inside method body: Type propName.accessor() { body } or = expr;
        local_property_getter_declaration: $ => seq(
            optional($.doc_comment),
            repeat($.annotation),
            optional(seq($.visibility_modifier, repeat($.annotation))),
            $.type_expression,
            $.identifier,
            '.',
            $.identifier,
            $.parameters,
            choice($.block, seq('=', $._expression, ';')),
        ),

        // Labeled statement: Label: for/while/do/switch/if/try/block
        // Labeled try is used for exception reference: Recovery: try {...} then Recovery.exception
        // Higher precedence to prefer label interpretation over type_name
        labeled_statement: $ => prec(1, seq(
            field('label', $.identifier),
            ':',
            field('body', choice($.for_statement, $.while_statement, $.do_statement, $.switch_statement, $.if_statement, $.try_statement, $.block)),
        )),

        // Constructor delegation: construct ConstructorName(args);
        construct_delegation: $ => seq(
            'construct',
            $.type_name,
            $.arguments,
            ';',
        ),

        // Tuple assignment: (Type1 x, Type2 y) = expr; or (x, this.y) = expr;
        // The opening `(` is the external `$._tuple_assign_lparen` token --
        // the scanner peeks past the matching `)` for `=` and only fires
        // when the shape is unambiguously a tuple_assignment, so this rule
        // is selected deterministically at the `(` shift -- even for shapes
        // like `(i1, Int i2) = testMultiReturns(0);` where `(i1, Int i2)`
        // would otherwise read as a `tuple_type` (committing the LR parser
        // to `variable_declaration` before precedence / prec.dynamic biases
        // on the element-level rules can apply). See
        // ScannerSpec.kt::TUPLE_ASSIGN_LPAREN for the peek-ahead logic.
        //
        // prec(2) is retained as a defense-in-depth bias against
        // `variable_declaration`'s typed-form prec(1) for any state where
        // the LALR generator still sees both as candidates.
        tuple_assignment: $ => prec(2, seq(
            $._tuple_assign_lparen,
            $.tuple_assignment_element,
            repeat1(seq(',', $.tuple_assignment_element)),
            ')',
            '=',
            $._expression,
            ';',
        )),

        // Element in tuple assignment: can be typed (Type x), untyped (x, this.y),
        // val/var, or wildcard (_). The wildcard discards the corresponding
        // tuple slot, used pervasively in lib_ecstasy/.../maps where
        // `(_, Int index) = contents.binarySearch(...)` ignores the boolean
        // returned alongside the typed slot of interest.
        // Annotations are allowed on typed forms; this is how multi-return
        // assignments like `(@Future Int v1, @Future Int v2) = svc.multiReturn(...)`
        // declare async futures via tuple destructuring.
        // Examples: (Type x, Int y), (x, this.y), (_, Int x), (val x, Int y),
        //           (@Future Int v1, @Future Int v2)
        //
        // The bare-existing-variable alt is intentionally narrowed to
        // `identifier | member_expression | index_expression` (NOT a full
        // `_expression`). With the external `$._tuple_assign_lparen`
        // forcing LR commit at `(`, a full `_expression` alt was a trap:
        // typed elements like `UInt8 left` could LOSE to a failing
        // `_expression` parse of `UInt8 left` (which can't backtrack once
        // committed). The narrow alt accepts the shapes that actually
        // appear in real code as bare-LHS slots -- a single identifier
        // (e.g. `i1`, `offset`, `error`), a member-access chain (e.g.
        // `this.growAt`), or an array/map subscript (e.g.
        // `quotients[i]`) -- and fails fast on anything else, so the
        // typed alt wins cleanly when present.
        tuple_assignment_element: $ => choice(
            seq(repeat($.annotation), choice('val', 'var'), optional($.type_expression), $.identifier),
            seq(repeat($.annotation), $.type_expression, $.identifier),
            $.wildcard,
            choice($.identifier, $.member_expression, $.index_expression),
        ),

        // Statement implementations
        // Variable declarations can be:
        // - val x = expr;  or  var x = expr;  (with optional type)
        // - Type x = expr;  (explicit type without val/var)
        // - @Annotation Type x = expr;  (with annotations)
        // - private Type x = expr;  (with visibility modifier for local captures)
        // - static Type x = expr;  (local static property)
        // - function ReturnType varName(ParamTypes) = expr;  (function variable)
        variable_declaration: $ => choice(
            // val/var form: val x = expr or var Type x = expr
            // Wildcard `_` is allowed as the name to discard the value:
            // `val _ = computeAndIgnore();`
            seq(
                repeat($.annotation),
                optional($.visibility_modifier),
                choice('val', 'var'),
                optional(field('type', $.type_expression)),
                field('name', choice($.identifier, $.wildcard)),
                optional(seq(choice('=', ':='), field('value', $._value))),
                ';',
            ),
            // Typed form without val/var: @Annotation private static Type x = expr;
            // The wildcard discards the value here too: `Int _ = node.value;`
            // prec(1) to prefer variable declaration over expression statement when ambiguous
            prec(1, seq(
                repeat($.annotation),
                optional($.visibility_modifier),
                optional('static'),
                field('type', $.type_expression),
                field('name', choice($.identifier, $.wildcard)),
                optional(seq(choice('=', ':='), field('value', $._value))),
                ';',
            )),
            // Named function type form: function ReturnType varName(ParamTypes) = lambda;
            seq(
                repeat($.annotation),
                optional($.visibility_modifier),
                field('type', $.named_function_type),
                optional(seq('=', field('value', $._expression))),
                ';',
            ),
        ),

        // Conditional declaration: val x := expr or Type x := expr (used in if/while conditions)
        // Also supports: Type x ?= expr (not-null assignment)
        // Also supports tuple destructuring: (Type1 x, Type2 y) := expr
        conditional_declaration: $ => seq(
            choice(
                seq(choice('val', 'var'), optional($.type_expression), $.identifier),
                seq($.type_expression, $.identifier),
                $.conditional_tuple_pattern,
            ),
            choice(':=', '?='),
            $._expression,
        ),

        // Tuple pattern for conditional declaration: (Type1 x, Type2 y) or (_, val x) or (val x, Int y)
        // Supports wildcards, val/var keywords, and explicit types
        // Allows trailing comma: (Type1 x, Type2 y,) := expr
        conditional_tuple_pattern: $ => seq(
            '(',
            $.conditional_tuple_element,
            repeat1(seq(',', $.conditional_tuple_element)),
            optional(','),  // Allow trailing comma
            ')',
        ),
        // Element in conditional tuple pattern: wildcard, val/var identifier, Type identifier, or bare identifier
        // Bare identifier allows reassignment of existing variables: (Type1 new, existing) := expr
        conditional_tuple_element: $ => choice(
            $.wildcard,
            seq(choice('val', 'var'), optional($.type_expression), $.identifier),
            seq($.type_expression, $.identifier),
            $.identifier,  // Bare identifier for reassigning existing variable
        ),

        // Dangling else: `if (a) if (b) x else y` - else binds to nearest if (right associativity)
        // Supports conditional declaration: if (val x := expr) or if (Type x := expr)
        // Also supports multiple conditions: if (cond1, cond2, ...) where each can be expr or decl
        if_statement: $ => prec.right(seq(
            'if',
            '(',
            field('condition', $.if_condition),
            repeat(seq(',', field('condition', $.if_condition))),
            ')',
            field('consequence', $._statement),
            optional(seq('else', field('alternative', $._statement))),
        )),

        // A condition in an if/while statement: expression or conditional declaration
        if_condition: $ => choice($._expression, $.conditional_declaration),

        for_statement: $ => seq(
            'for',
            '(',
            choice(
                // for (val name : iterable) or for (var name : iterable) - prefer val/var keywords first
                prec(2, seq('val', $._identifier_or_context_keyword, ':', field('iterable', $._expression))),
                prec(2, seq('var', $._identifier_or_context_keyword, ':', field('iterable', $._expression))),
                // for (Type name : iterable)
                prec(1, seq($.type_expression, $._identifier_or_context_keyword, ':', field('iterable', $._expression))),
                // for (name : iterable) - bare identifier: assigns a variable that already exists
                // Higher precedence to prefer this over type_expression interpretation
                prec(3, seq($.identifier, ':', field('iterable', $._expression))),
                seq($.for_tuple_destructure, ':', field('iterable', $._expression)),
                // Traditional for loop: for (init; condition; update)
                // init can be a variable declaration (Type name = expr) or expression
                // update can have multiple comma-separated expressions: for (i = 0; i < n; i++, j++)
                seq(optional($.for_initializer), ';', optional($._expression), ';', optional(commaSep1($._expression))),
            ),
            ')',
            field('body', $._statement),
        ),

        // For loop initializer: either an expression, variable declaration(s), or tuple assignment
        // Supports multiple declarations: for (Int i = 0, Int c = size; ...)
        // Supports tuple assignment: for ((Type1 x, Type2 y) = expr; ...)
        for_initializer: $ => choice(
            $.for_tuple_assignment,
            $.for_var_declarations,
            $._expression,
        ),
        // Tuple assignment in for initializer: (Type1 x, Type2 y) = expr
        for_tuple_assignment: $ => seq(
            '(',
            $.tuple_assignment_element,
            repeat1(seq(',', $.tuple_assignment_element)),
            ')',
            '=',
            $._expression,
        ),
        // Multiple variable declarations in for initializer.
        // Annotations are allowed before the type, e.g. `for (@Watch(x) Int i = 3; ...)`.
        for_var_declarations: $ => seq(
            repeat($.annotation), $.type_expression, $.identifier, '=', $._expression,
            repeat(seq(',', repeat($.annotation), $.type_expression, $.identifier, '=', $._expression)),
        ),

        // Tuple destructuring pattern for for-each:
        //   for ((Type1 name1, Type2 name2) : iter)        -- typed bindings
        //   for ((_, _) : map)                              -- both wildcards (discard)
        //   for ((_, Int index) : pairs)                    -- mixed
        // Elements may declare a typed binding, discard a value, or assign an existing target.
        for_tuple_destructure: $ => seq(
            '(',
            $._for_tuple_destructure_element,
            repeat1(seq(',', $._for_tuple_destructure_element)),
            ')',
        ),
        _for_tuple_destructure_element: $ => choice(
            $.wildcard,
            seq($.type_expression, $.identifier),
            $.identifier,
            $.member_expression,
            $.index_expression,
        ),

        // Supports conditional declaration: while (Element x := expr)
        // Supports multiple conditions: while (cond1, cond2)
        while_statement: $ => seq('while', '(', field('condition', $.if_condition), repeat(seq(',', field('condition', $.if_condition))), ')', field('body', $._statement)),
        // Do-while supports multiple conditions: do { } while (cond1, cond2 := expr);
        do_statement: $ => seq('do', $._statement, 'while', '(', $.if_condition, repeat(seq(',', $.if_condition)), ')', ';'),

        // Switch statement (traditional form with statements)
        // Can have inline variable declarations: switch (Type name = expr)
        // Much higher precedence than switch_expression (100 vs 1) to strongly prefer statements
        // when both could match. This helps GLR resolve switch with break; as statement not expression.
        switch_statement: $ => prec(100, seq(
            'switch',
            '(',
            commaSep1(choice($.switch_variable_declaration, $._expression)),
            ')',
            '{',
            repeat($.case_clause),
            '}',
        )),

        // Switch expression (returns a value): switch (x) { case A: value; }
        // Can have inline variable declarations: switch (Type name = expr)
        // Very low precedence (-1000) to strongly prefer switch_statement when both could match
        switch_expression: $ => prec(-1000, seq(
            'switch',
            '(',
            commaSep1(choice($.switch_variable_declaration, $._expression)),
            ')',
            '{',
            repeat($.expression_case_clause),
            '}',
        )),

        // Variable declaration inside switch expression:
        // - Type name = expr
        // - val name = expr (or val Type name = expr)
        switch_variable_declaration: $ => choice(
            seq(choice('val', 'var'), optional($.type_expression), $.identifier, '=', $._expression),
            seq($.type_expression, $.identifier, '=', $._expression),
        ),

        // Case clause for switch statements (can contain statements)
        // prec(7) > prec(5) to prefer statement case clauses over expression case clauses
        // when both could match (e.g., case with TODO)
        // Supports stacked fall-through labels in any combination:
        //   case 'A': case 'B': statements...
        //   default: case 'A': statements...
        //   case 'A': default: statements...
        // The leading repeat allows any mix of `case <pattern>:` and `default:` labels
        // (with their own colons). The final label closes with the trailing ':'.
        case_clause: $ => prec(7, seq(
            repeat(choice(seq('case', $.case_pattern, ':'), seq('default', ':'))),
            choice(seq('case', $.case_pattern), 'default'),
            ':',
            repeat($._statement),
        )),

        // Expression case clause for switch expressions (returns value with semicolon)
        // prec(5) ensures the ':' is consumed by the clause, not by typed_literal (prec(2))
        // Supports fall-through cases: case 'A': case 'B': value;
        //
        // CRITICAL: TODO handling is split between two scanner tokens:
        // - _todo_freeform_text: consumes to EOL (used in statements via todo_statement)
        // - _todo_freeform_until_semi: stops at ';' (used here in expressions)
        //
        // For expression_case_clause:
        // - seq($._expression, ';') handles normal expressions
        // - seq('TODO', ..., ';') handles TODO with freeform text
        // - prec(-500, 'TODO') handles bare TODO as LAST RESORT (very low precedence)
        //   This ensures switch_statement is preferred when there's ambiguity
        expression_case_clause: $ => prec(5, seq(
            repeat(choice(seq('case', $.case_pattern, ':'), seq('default', ':'))),
            choice(seq('case', $.case_pattern), 'default'),
            ':',
            choice(
                seq($._expression, ';'),
                seq('TODO', optional($._todo_freeform_until_semi), ';'),
                prec(-500, 'TODO'),  // Bare TODO - very low precedence, only as last resort
            ),
        )),

        // Case pattern: single expression, comma-separated expressions, type expression, or tuple pattern
        // Supports: case 'P', 'p':  (multiple values in one case)
        // Supports: case List<String>: (type pattern matching)
        // prec(5) on the entire pattern prevents else_expression (Expr:Fallback) from consuming
        // the colon that should terminate the case pattern
        case_pattern: $ => prec(5, choice(
            $.type_expression,              // Type pattern: case List<String>:
            commaSep1($._expression),       // Value patterns: case 1, 2, 3:
            $.tuple_pattern,                // Tuple pattern: case (a, b):
        )),

        // Tuple pattern for switch: case (Lesser, _):
        tuple_pattern: $ => seq('(', commaSep1($.pattern_element), ')'),
        pattern_element: $ => choice($._expression, $.wildcard),
        wildcard: $ => '_',

        // Try statement can have resources: try (expr), try (Type var = expr), try (val var = expr)
        try_statement: $ => seq(
            'try',
            optional(seq('(', commaSep1($.try_resource), ')')),
            field('body', $.block),
            repeat($.catch_clause),
            optional(seq('finally', field('finally_body', $.block))),
        ),

        // Try resource can be expression or variable declaration
        // prec(2) ensures val/var form is preferred over expression
        // Supports wildcard _ as identifier for discarding: try (val _ = new Timeout())
        try_resource: $ => choice(
            prec(2, seq(optional(choice('val', 'var')), $.type_expression, choice($.identifier, '_'), '=', $._expression)),
            prec(2, seq(choice('val', 'var'), choice($.identifier, '_'), '=', $._expression)),
            $._expression,
        ),

        catch_clause: $ => seq(
            'catch',
            '(',
            field('type', $.type_expression),
            field('name', $.identifier),
            ')',
            field('body', $.block),
        ),

        // Using statement: using (resource) { block }
        using_statement: $ => seq(
            'using',
            '(',
            commaSep1($.using_resource),
            ')',
            $.block,
        ),

        // Using resource can be:
        // - val/var id = expr
        // - val/var Type id = expr
        // - Type id = expr (explicit type, no val/var)
        // - expr (bare expression, treated as val _ = expr)
        // prec(2) on the variable declaration form to prefer it over bare expression
        using_resource: $ => choice(
            prec(2, seq(
                optional(choice('val', 'var')),
                optional($.type_expression),
                $.identifier,
                '=',
                $._expression,
            )),
            $._expression,
        ),

        return_statement: $ => seq('return', optional(commaSep1($._expression)), ';'),
        break_statement: $ => seq('break', optional($.identifier), ';'),
        continue_statement: $ => seq('continue', optional($.identifier), ';'),
        throw_statement: $ => seq('throw', $._expression, ';'),

        // Assert can have: assert cond1, cond2, ... as message;
        // Where conditions can be expressions or conditional declarations
        // Conditions are optional: `assert as message;` is valid (always true, just emits message)
        // prec(2) ensures assert_statement is preferred over expression_statement with assert_expression
        assert_statement: $ => prec(2, seq(
            choice('assert', $.assert_variant),
            optional(seq(
                $.assert_condition,
                repeat(seq(',', $.assert_condition)),
            )),
            optional(seq('as', $._expression)),
            ';',
        )),
        // Assert conditions accept expressions and conditional declarations,
        // and additionally `!(cond_decl)` -- a negated typed conditional
        // binding used to assert that a `:=` form *fails*: e.g.
        // `assert !(Color c := next());` asserts that next() does not yield
        // a Color. The negation cannot be folded into `_expression` because
        // `parenthesized_expression` only wraps expressions, not declarations.
        assert_condition: $ => choice(
            $._expression,
            $.conditional_declaration,
            seq('!', '(', $.conditional_declaration, ')'),
        ),
        // Assert variants. `assert:rnd` accepts an optional sample-rate
        // argument: `assert:rnd(100) cond` fires roughly once per 100
        // invocations. The other variants do not -- and `assert:arg`
        // specifically is followed by a parenthesized conditional
        // declaration (`assert:arg (Type x, Type y) := expr`), so we
        // intentionally do *not* offer them an arg-list slot here, to
        // avoid swallowing the tuple pattern.
        assert_variant: $ => choice(
            prec.right(seq('assert:rnd', optional(seq('(', commaSep1($._expression), ')')))),
            'assert:arg',
            'assert:bounds',
            'assert:TODO',
            'assert:once',
            'assert:test',
            'assert:debug',
        ),

        // TODO statement: standalone TODO without semicolon (XTC compiler injects semicolon)
        // Allows: TODO, TODO(msg), TODO freeform text - all without trailing semicolon
        // NOTE: Freeform text has its OWN rule with higher precedence to ensure it's tried first.
        todo_statement: $ => choice(
            $.todo_freeform_only,  // TODO with freeform text (must be tried first)
            prec(1, seq($.todo_expression, optional(';'))),  // TODO or TODO(expr) as statement
        ),

        // TODO with freeform text - separate rule with high precedence
        // This ensures "TODO text" is parsed as freeform, not as bare TODO + something else
        todo_freeform_only: $ => prec(10, seq('TODO', $._todo_freeform_text)),

        // Self-terminating TODO assignment: x = TODO freeform text (no ; needed)
        // In XTC, TODO freeform text consumes everything to EOL, so no ; is needed.
        // This handles assignment expressions where RHS is TODO with freeform text.
        // Bare TODO freeform is handled by todo_statement (which uses todo_expression).
        todo_freeform_statement: $ => prec(4, seq(
            $._expression, '=', 'TODO', $._todo_freeform_text,
        )),

        // prec(-100) makes expression_statement lower priority than switch_statement (prec(100))
        // This ensures that `switch (...) {...}` in statement context is parsed as switch_statement,
        // not as expression_statement containing switch_expression
        expression_statement: $ => prec(-100, seq($._expression, ';')),

        // Expressions
        // Contextual keywords remain legal variable names, including those
        // also recognized as keyword types by the lexer.
        _expression: $ => choice(
            $.assignment_expression,
            $.else_expression,
            $.ternary_expression,
            $.binary_expression,
            $.unary_expression,
            $.postfix_expression,
            $.call_expression,
            $.safe_call_expression,
            $.async_call_expression,
            $.member_expression,
            $.index_expression,
            $.safe_index_expression,
            $.new_expression,
            $.lambda_expression,
            $.switch_expression,
            $.throw_expression,
            $.assert_expression,
            $.todo_expression,
            $.tuple_expression,
            $.reference_expression,
            $.parenthesized_expression,
            $.this_expression,
            $.super_expression,
            // Block expression: { statements; return expr; } used as expression
            // Example: Type x = { ... return value; };
            $.statement_expression,
            // Array type literal as expression - for type comparisons like: type == Byte[], Element?[]
            // Placed before identifier to give priority in ambiguous cases
            $.array_type_literal,
            // Generic type literal as expression - for type literals like: Type x = Map<Key, Value>
            // Also handles qualified type names with type args: Map<Serializable.Key, Serializable.Value>
            $.generic_type,
            // Member type literal as expression - for virtual-child type literals like:
            // Type x = Base<Int>.Child2<String>. Without this, the trailing <String> after
            // a member access is mis-parsed as a binary '<' / '>' comparison chain.
            // The static precedence on `member_type`'s with-type-arguments form (above)
            // makes it outrank `member_expression`, so no GLR conflict is needed here.
            $.member_type,
            // Parenthesized type as expression - for type method calls: (immutable).and(type)
            // In XTC, types are first-class values and methods can be called on them
            $.parenthesized_type,
            $.identifier,
            // Context keywords as identifiers (variable names)
            alias('var', $.identifier),
            alias('val', $.identifier),
            alias('module', $.identifier),
            alias('package', $.identifier),
            alias('class', $.identifier),
            alias('service', $.identifier),
            alias('const', $.identifier),
            alias('enum', $.identifier),
            alias('struct', $.identifier),
            $._literal,
            // Wildcard _ used as expression for partial function application
            $.wildcard,
            // Template buffer $ reference (for $.addAll() etc. inside template expressions)
            $.template_buffer,
        ),

        // Assignment expression - operators from model
        assignment_expression: $ => prec.right(1, seq(field('left', $._expression), choice('=', '+=', '-=', '*=', '/=', '%=', '&=', '|=', '^=', '<<=', '>>=', '>>>=', ':=', '?=', '?:=', '&&=', '||='), field('right', $._expression))),

        // Else expression: provides fallback for short-circuit expressions
        // Example: maxLength?.size() : 0  (if null, use 0)
        // Binds looser than ternary - parseElseExpression wraps parseTernaryExpression
        else_expression: $ => prec.right(0, seq($._expression, ':', $._expression)),

        // Ternary needs high precedence to compete with postfix ? operator
        // When we see expr ? expr : expr, prefer ternary over expr? followed by partial parse
        ternary_expression: $ => prec.right(17, seq($._expression, '?', $._expression, ':', $._expression)),

        // Binary expression - generate from model operators grouped by precedence
        binary_expression: $ => choice(
            prec.left(0, seq($._expression, '_', $._expression)),
            prec.right(2, seq($._expression, '?:', $._expression)),
            prec.left(3, seq($._expression, choice('||', '^^'), $._expression)),
            prec.left(4, seq($._expression, '&&', $._expression)),
            prec.left(5, seq($._expression, '|', $._expression)),
            prec.left(6, seq($._expression, '^', $._expression)),
            prec.left(7, seq($._expression, '&', $._expression)),
            prec.left(8, seq($._expression, choice('==', '!='), $._expression)),
            prec.left(9, seq($._expression, choice('<', '<=', '>', '>=', '<=>'), $._expression)),
            prec.left(10, seq($._expression, choice('..', '>..', '..<', '>..<'), $._expression)),
            prec.left(11, seq($._expression, choice(seq('<', token.immediate('<')), seq('>', token.immediate('>')), seq('>', token.immediate('>'), token.immediate('>'))), $._expression)),
            prec.left(12, seq($._expression, choice('+', '-'), $._expression)),
            prec.left(13, seq($._expression, choice('*', '/', '%', '/%'), $._expression)),
            prec.right(15, seq($._expression, '<-', $._expression))
        ),

        // Unary operators - prefix operators from model (those that make sense as prefix)
        unary_expression: $ => prec.right(16, seq(choice('!', '~', '-', '+', '++', '--'), $._expression)),

        // Postfix operators (including ? for short-circuit)
        // The ? postfix is used for short-circuit expressions: expr? means "short-circuit if null"
        postfix_expression: $ => prec.left(16, seq($._expression, choice('++', '--', '!', '?'))),

        // Member access
        // Call expression: regular call expr(args) or async call expr^(args)
        // Safe call: expr?(args) for null-safe invocation (if expr is null, returns null)
        call_expression: $ => prec.left(17, seq(field('function', $._expression), optional($.type_arguments), field('arguments', $.arguments))),
        safe_call_expression: $ => prec.left(17, seq($._expression, $.safe_arguments)),
        safe_arguments: $ => seq('?(', commaSep(choice($.named_argument, $._expression, $.type_expression)), ')'),
        // Async call: expr^(args) for fire-and-forget asynchronous invocation
        // Uses token('^(') as a single lexer token to avoid conflict with ^ XOR operator
        async_call_expression: $ => prec.left(17, seq($._expression, optional($.type_arguments), $.async_arguments)),
        async_arguments: $ => seq(token('^('), commaSep(choice($.named_argument, $._expression, $.type_expression)), ')'),
        // Member expression supports:
        // - Regular: expr.name
        // - Reference: expr.&name (no-dereference property access)
        member_expression: $ => prec.left(17, seq(field('object', $._expression), choice('.', '?.'), optional('&'), field('member', $.identifier))),
        index_expression: $ => prec.left(17, seq(field('object', $._expression), '[', commaSep1($._expression), ']')),
        // Safe index expression: arr?[index] for null-safe indexing (if arr is null, returns null)
        // Uses '?' followed by immediate '[' rather than '?[' as single token to avoid conflict with Type?[]
        safe_index_expression: $ => prec.left(17, seq($._expression, '?', token.immediate('['), commaSep1($._expression), ']')),

        // Reference expression: &name (creates a reference to a property/variable)
        // Reference (no-dereference) expression: &identifier or &this:xxx
        reference_expression: $ => seq('&', choice($.identifier, $.this_expression)),

        // Array type literal as expression - for type comparisons like: type == Byte[]
        // Also supports generic array types: type == Map<String, Int>[]
        // Also supports nullable array types: Element?[]
        array_type_literal: $ => seq(choice($.generic_type, $.type_name), optional('?'), '[', optional($._array_dims), ']'),

        // new Type(args), new Type[size], new Type[], new Type[size](initializer), or expr.new(args)
        // Also supports anonymous inner classes: new Type(args) { body }
        // Also supports annotated new: new @Annotation Type(args) (applies mixin to new instance)
        // Also supports outer new: expr.new TypeName(args) creates instance in outer context
        // prec.left on the array form ensures the optional initializer arguments are greedily consumed
        new_expression: $ => choice(
            seq('new', repeat($.annotation), field('type', $.type_expression), field('arguments', $.arguments), optional(field('body', $.anonymous_inner_class_body))),
            // One size per dimension, e.g. `new Int[7, (i) -> -1]` (the reference parser reads an argument list)
            prec.left(seq('new', repeat($.annotation), field('type', $.type_expression), '[', commaSep1(field('size', $._expression)), ']', optional(field('arguments', $.arguments)))),
            seq('new', repeat($.annotation), field('type', $.type_expression), '[', ']'),  // empty array: new Type[]
            seq(field('object', $._expression), '.', 'new', repeat($.annotation), field('type', $.type_expression), field('arguments', $.arguments)),  // outer new: expr.new [@Anno(...)]* Type(args)
            seq(field('object', $._expression), '.', 'new', field('arguments', $.arguments)),  // expr.new(args) - outer copy
            seq('new', field('arguments', $.arguments)),  // new(args) - copy constructor (virtual new)
        ),

        // A variable's initial value: an expression, or an annotated type literal, e.g. `Class<Base> clz = @M Base;`
        // (the reference parser reads a type expression for a leading '@' in primary position). The
        // annotated type is not an _expression, where it would compete with annotated declarations
        // such as `@Inject ecstasy.io.Console console;` at the start of a statement.
        _value: $ => choice($._expression, $.annotated_type_literal),
        annotated_type_literal: $ => seq(repeat1($.annotation), $.type_expression),

        // Anonymous inner class body
        anonymous_inner_class_body: $ => seq('{', repeat($._class_member), '}'),

        // Throw expression: throw can be used as an expression in lambdas
        throw_expression: $ => seq('throw', $._expression),

        // Assert expression: assert can be used as an expression (e.g., in ?: or safe-call-else)
        // Used in patterns like: value?.method() : assert
        // Can include an optional message: `assert as $"error"` in expression context
        // Also supports assert variants: assert:bounds, assert:arg, etc.
        // prec.left ensures `as` binds to assert (not an outer context)
        assert_expression: $ => prec.left(seq(choice('assert', $.assert_variant), optional(seq('as', $._expression)))),

        // TODO expression: placeholder for unimplemented code, throws UnsupportedOperation
        // Forms: TODO, TODO(), TODO(message) - NO freeform text here!
        //
        // NOTE: Freeform text (`TODO some text`) is NOT included in todo_expression.
        // It's only available in todo_statement (for statement context) and
        // expression_case_clause (with _todo_freeform_until_semi for expression context).
        // This prevents freeform from consuming ';' that expression contexts need.
        //
        // prec.left ensures parens are greedily consumed
        todo_expression: $ => prec.left(choice(
            prec(2, seq('TODO', '(', optional($._expression), ')')),  // TODO(expr)
            prec(1, 'TODO'),  // Standalone TODO
        )),

        // A lambda's expression body extends as far right as it can: `x -> foo(x)` calls foo in the
        // body, `s -> s.size` reads the size in it, and `x -> x + 1` adds in it. The lowest
        // precedence, right-associative, makes every operator after the arrow continue the body;
        // `->` is no binary operator, so only a lambda takes it. A block body takes the highest
        // precedence instead, so that the block is the lambda's body rather than a statement
        // expression.
        lambda_expression: $ => choice(
            prec.right(0, seq(field('parameters', $._lambda_parameters), '->', field('body', $._expression))),
            prec(18, seq(field('parameters', $._lambda_parameters), '->', field('body', $.block))),
        ),
        // `x ->`, `_ ->`, `(Int x, Int y) ->`, or untyped `(x, _) ->`; a parameter may be named `val` or `var`
        _lambda_parameters: $ => choice(
            $._identifier_or_context_keyword,
            $.wildcard,
            $.parameters,
            alias($.lambda_parameter_names, $.parameters),
        ),
        // The parameters of a lambda without types, `(a, b) -> a + b`. Each is a `parameter` with a
        // `name` field, as a typed one is, or a wildcard `_` for an argument the lambda ignores.
        lambda_parameter_names: $ => seq('(', commaSep1(alias($.lambda_parameter_name, $.parameter)), ')'),
        lambda_parameter_name: $ => choice(field('name', $._identifier_or_context_keyword), $.wildcard),
        parenthesized_expression: $ => seq('(', $._expression, ')'),

        // this expression: this, this:class, this:struct, this:module, this:service,
        // this:private, this:protected, this:public, this:target
        this_expression: $ => choice(
            'this',
            'this:class',
            'this:module',
            'this:struct',
            'this:service',
            'this:private',
            'this:protected',
            'this:public',
            'this:target',
        ),

        // super expression: super
        super_expression: $ => 'super',

        // Template buffer reference: $ inside template expressions refers to the StringBuffer
        // Example: {{if (cond) {$.addAll("text");}}}
        // This is a standalone $ that can be used with member access ($.method())
        // Safe because: $" matches template, $| matches multiline, $./ and $/ match file literals
        // Only bare $ followed by . (member access) needs this rule
        template_buffer: $ => '$',

        // Statement expression: a block used as an expression
        // Example: Type x = { var y = compute(); return y + 1; };
        // The block must contain statements and typically ends with a return
        statement_expression: $ => $.block,

        // Tuple expression: () or (a,) or (a, b) or (a, b, c)
        // Empty tuple () is a valid value (e.g., as default parameter).
        // Single-element tuple uses an explicit trailing comma `(expr,)` to
        // disambiguate from a parenthesized expression (which would be just `(expr)`).
        // prec(1) to prefer empty_tuple over parenthesized_expression or tuple_type.
        tuple_expression: $ => choice(
            prec(1, seq('(', ')')),  // Empty tuple
            prec(1, seq('(', $._expression, ',', ')')),  // Single-element tuple `(x,)`
            seq('(', $._expression, ',', commaSep1($._expression), ')'),  // 2+ elements
        ),

        // Arguments can include expressions, type expressions (for .is(), .as(), etc.), and named arguments
        // Named arguments: name=value (e.g., entrySeparator='&')
        // Trailing comma is allowed: method(arg1, arg2,)
        arguments: $ => seq('(', commaSep(choice($.named_argument, $._expression, $.type_expression)), optional(','), ')'),
        named_argument: $ => seq($.identifier, '=', $._expression),

        // Literals
        _literal: $ => choice(
            $.integer_literal,
            $.float_literal,
            $.string_literal,
            $.template_string_literal,
            $.multiline_template_literal,
            $.multiline_literal,
            $.multiline_hex_byte_literal,
            $.char_literal,
            $.boolean_literal,
            $.null_literal,
            $.list_literal,
            $.map_literal,
            $.typed_literal,
            $.file_literal,
            $.string_file_literal,
            $.relative_path_literal,
            $.path_literal,
            $.version_literal,
        ),

        // Integer literals support magnitude suffixes: K, M, G, T, P, E, Z, Y (case insensitive)
        // with optional B/I/IB suffix (e.g., 1K, 1Ki, 1KB, 1KiB, 1k, 1ki, 1kb, 1kib)
        integer_literal: $ => token(choice(
            /[0-9][0-9_]*([KkMmGgTtPpZzYy]([Ii]?[Bb]?)?)?/,
            // E is special - only treat as suffix if not followed by digit (else it's float exponent)
            /[0-9][0-9_]*[Ee]([Ii]?[Bb]?)/,
            /0[xX][0-9a-fA-F][0-9a-fA-F_]*/,
            /0[bB][01][01_]*/,
        )),

        float_literal: $ => /([0-9][0-9_]*)?\.[0-9][0-9_]*([eE][+-]?[0-9]+)?/,

        // Binary file/resource literal: #path - embeds a file as binary
        // Examples: #./CharCats.dat, #../data/file.bin, #file.txt
        file_literal: $ => /#\.{0,2}[/\w._-]+/,

        // String file/resource literal: $./path or $/path - embeds file contents as string
        // Examples: $./templates/file.txt, $/implicit.x, $../shared/data.txt
        // This is different from template strings ($"...") - it's a compile-time file include
        string_file_literal: $ => /\$\.{0,2}\/[\w._/-]+/,

        // Version literal: `v:` prefix followed by a version string. Examples:
        //   v:1, v:1.0, v:1.2.3, v:5.6.7.8-alpha, v:1.2-beta5,
        //   v:1.2beta5, v:1.2beta5+123-456.abc
        // Single-token form so the lexer commits to it before `typed_literal`
        // (which would otherwise try `v` (type) + `:` + literal); the token's
        // length (>= 3 for `v:N`) reliably beats the bare `v` identifier.
        version_literal: $ => /v:[a-zA-Z0-9._+-]+/,

        // Relative file/directory path literal as a primary expression:
        // `File f = ./IO.x;` or `Directory d = ../shared;`. The leading `./`
        // or `../` is what makes the token unambiguous against normal
        // expressions (regular identifiers cannot start with `./`).
        // The trailing portion is `*` (not `+`) so a bare `./` (current dir)
        // and bare `../` (parent dir) parse as a Directory literal too --
        // see `Directory dir = ./;` in `manualTests/.../literals.x`.
        // Distinct from `file_literal` (`#path`, embeds binary at compile
        // time) and `string_file_literal` (`$./path`, embeds string contents).
        relative_path_literal: $ => /\.\.?\/[\w./-]*/,

        // String literals with Unicode escapes: \\uXXXX and \\UXXXXXXXX
        string_literal: $ => /"([^"\\]|\\u[0-9a-fA-F]{4}|\\U[0-9a-fA-F]{8}|\\.)*"/,

        // Template string literal: $"Hello {name}!"
        // $" is a regular token; content/delimiters use external scanner
        template_string_literal: $ => seq(
            '$"',  // Regular token - tree-sitter lexer matches this
            repeat(choice(
                alias($._singleline_content, $.template_content),
                $.singleline_expression,
            )),
            alias($._singleline_end, $.template_end),
        ),

        // Embedded expression in single-line template: {expr} or {name=} shorthand or {{statements}}
        // The {name=} shorthand is XTC-specific: displays "name={value}" for debugging
        // Statement blocks: {{...}} - scanner handles entire block including nested braces
        singleline_expression: $ => choice(
            // Statement block {{...}} - scanner consumes entire block as single token
            alias($._singleline_stmt_block, $.template_statement_block),
            // Simple expression or shorthand
            seq(
                alias($._singleline_expr_start, $.interpolation_start),
                choice(
                    seq($._expression, '='),  // Shorthand: {name=} or {obj.prop=} shows "name={value}"
                    $._expression,
                ),
                alias($._template_expr_end, $.interpolation_end),
            ),
        ),

        // Multiline template literal: $|line {expr}
        //                              |continuation
        // $| is a regular token; content/delimiters use external scanner
        multiline_template_literal: $ => seq(
            '$|',  // Regular token - tree-sitter lexer matches this
            repeat(choice(
                alias($._multiline_content, $.template_content),
                $.multiline_expression,
            )),
            alias($._multiline_end, $.template_end),
        ),

        // Embedded expression in multiline template: {expr} or {name=} shorthand or {{statements}}
        // Statement blocks: {{...}} - scanner handles entire block including nested braces and | continuations
        multiline_expression: $ => choice(
            // Statement block {{...}} - scanner consumes entire block as single token
            alias($._multiline_stmt_block, $.template_statement_block),
            // Simple expression or shorthand
            seq(
                alias($._multiline_expr_start, $.interpolation_start),
                choice(
                    seq($._expression, '='),  // Shorthand: {name=} or {obj.prop=} shows "name={value}"
                    $._expression,
                ),
                alias($._template_expr_end, $.interpolation_end),
            ),
        ),

        // Template statement block: content inside {{...}} in templates
        // The scanner handles brace depth tracking and | continuation markers
        // This rule just provides a named node for the aliased content
        template_statement_block: $ => 'PLACEHOLDER_NEVER_MATCHED',

        // Multiline plain literal (no interpolation): \|content
        //                                              | continuation
        multiline_literal: $ => token(/\\\|[^\n]*(\\?\n[ \t]*\|[^\n]*)*/),
        // Multiline hex byte literal: #|content
        //                              | continuation
        // Embeds the concatenated hex digits (with whitespace and `_`
        // separators ignored) as a Byte[] constant. Same line-continuation
        // shape as `multiline_literal` (each continuation line begins with
        // `|`), only the prefix differs (`#|` instead of `\|`).
        multiline_hex_byte_literal: $ => token(/#\|[^\n]*(\\?\n[ \t]*\|[^\n]*)*/),
        // Character literal: 'c', '\\n', '\\u0000', '\\U00010000'
        // Supports Unicode escapes: \\uXXXX (4 hex digits) and \\UXXXXXXXX (8 hex digits)
        char_literal: $ => /'([^'\\]|\\u[0-9a-fA-F]{4}|\\U[0-9a-fA-F]{8}|\\.)'/,

        boolean_literal: $ => choice('True', 'False'),
        null_literal: $ => 'Null',

        // Array/list literals allow trailing comma: [A, B, C,]
        list_literal: $ => seq('[', commaSep($._expression), optional(','), ']'),
        map_literal: $ => seq('[', commaSep($.map_entry), optional(','), ']'),
        map_entry: $ => seq($._expression, '=', $._expression),

        // Typed literal: Type:value where value is a literal
        // Examples: Duration:0S, Int:42, Map:[], List:[1,2,3], Date:2024-01-26,
        //           Time:1999-12-25T12:01:23.456Z, Path:/sys/info, Path:./,
        //           Directory:./more/
        // Use higher precedence to prefer typed_literal interpretation
        typed_literal: $ => prec(2, seq($.type_expression, ':', choice(
            $.list_literal,
            $.map_literal,
            $.path_literal,
            $.relative_path_literal,
            $.time_literal,
            $.date_literal,
            $.duration_literal,
            $.integer_literal,
            $.float_literal,
            $.string_literal,
            $.char_literal,
            $.boolean_literal,
        ))),

        // Path literal: /path/to/something or /path/to/file.ext
        // Used with typed literals like Path:/sys/info AND as a primary
        // expression (`Path p = /path/to/file.txt`).
        //
        // The first char after `/` must be alphanumeric or `_`, NOT `/`
        // or `*`. This is what disambiguates the path token from
        // `//` (line_comment start) and `/*` (block_comment start) when
        // path_literal is reachable from `_literal`. The regex used to
        // accept `[a-zA-Z0-9_\-\.\/]*` for the entire tail; that produced
        // a longer match than `//` for line-comment starts and the
        // lexer (tree-sitter prefers longest match) silently consumed
        // line-comment prefixes as path_literals in expression-statement
        // start states. Constraining the first body char fixes that.
        path_literal: $ => /\/[a-zA-Z0-9_][a-zA-Z0-9_\-\.\/]*/,

        // Duration literal: ISO-8601 format (P prefix optional in XTC shorthand)
        // Examples: PT1H30M (1 hour 30 min), P1D (1 day), 30S (30 seconds), PT0S (0 seconds),
        //           0.5S (half a second), PT0.001S (1 millisecond),
        //           P3DT4H5M6S, P1DT1H1M1.23456S (with internal T separating date/time parts)
        // The inner `T?` lets the ISO date/time separator appear before any time-side
        // unit-digit pair, not just at the start.
        duration_literal: $ => /P?(T?[0-9]+(\.[0-9]+)?[YMDHS])+/i,

        // Date literal: YYYY-MM-DD or YYYYMMDD (compact ISO 8601 form).
        // Used in typed literals like Date:2024-01-26 or Date:20240126.
        date_literal: $ => /[0-9]{4}-?[0-9]{2}-?[0-9]{2}/,

        // Time/datetime literal: ISO 8601 datetime forms.
        //   Standard: YYYY-MM-DDTHH:MM:SS[.fff][TZ]
        //   Compact:  YYYYMMDDTHHMMSS[.fff][TZ]
        //   Timezone: Z (UTC) or +HH:MM / -HH:MM (colon optional, hours 1-2 digits)
        // Used in typed literals like Time:1999-12-25T12:01:23.456Z.
        time_literal: $ => /[0-9]{4}-?[0-9]{2}-?[0-9]{2}T[0-9]{2}:?[0-9]{2}:?[0-9]{2}(\.[0-9]+)?(Z|[+-][0-9]{1,2}:?[0-9]{2})?/,

        // Identifiers and names
        // type_name can be a simple identifier or a qualified name (e.g., ecstasy.io.Channel)
        identifier: $ => /[\p{L}_][\p{L}\p{M}\p{N}\p{Sc}_]*/,
        // Context keywords (val, var, etc.) can be used as identifiers in some contexts
        // Use alias to create visible identifier nodes when keywords are used as names
        _identifier_or_context_keyword: $ => choice($.identifier, alias('val', $.identifier), alias('var', $.identifier)),
        type_name: $ => choice($.identifier, $.qualified_type_name),
        qualified_type_name: $ => prec.left(sep1($.identifier, '.')),
        qualified_name: $ => sep1($.identifier, '.'),

        // Annotations - can have qualified names (e.g., @foo.bar.Baz)
        // Two forms: with arguments @Name(args) or without @Name
        // The form with arguments requires '(' immediately after name (no whitespace/newline)
        annotation: $ => choice(
            seq('@', field('name', $.qualified_name), token.immediate('('), commaSep(choice($._expression, $.type_expression)), ')'),
            seq('@', field('name', $.qualified_name)),
        ),

        // Visibility modifiers
        // Supports single visibility (public, private, protected) and dual visibility (public/private)
        visibility_modifier: $ => choice(
            // Single visibility
            'public', 'protected', 'private',
            // Dual visibility: public/private, protected/private, etc.
            seq(choice('public', 'protected', 'private'), '/', choice('public', 'protected', 'private')),
        ),

        // Comments
        // Note: block_comment explicitly excludes doc comments (/**) to prevent conflicts
        // when block_comment is used as an extra. Doc comments start with /** followed by
        // content, while block_comment matches /* NOT followed by another *.
        comment: $ => choice(
            $.line_comment,
            $.block_comment,
            $.doc_comment,
        ),

        line_comment: $ => token(seq('//', /.*/)),
        // Block comment: /* followed by (non-* OR */) then content until */
        // This regex ensures /** is NOT matched as a block comment
        block_comment: $ => token(seq('/*', choice(token.immediate(/[^*]/), token.immediate('/')), /([^*]|\*[^/])*\*?/, '/')),
        doc_comment: $ => token(seq('/**', /([^*]|\*[^/])*\*?/, '/')),
    },
});

function sep1(rule, separator) {
    return seq(rule, repeat(seq(separator, rule)));
}

function commaSep(rule) {
    return optional(commaSep1(rule));
}

function commaSep1(rule) {
    return seq(rule, repeat(seq(',', rule)));
}
