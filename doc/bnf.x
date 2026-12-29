
#
# misc
#

# a name is an identifier, which the Ecstasy spec defines; the context-sensitive keywords, such as
# "class" or "extends", are names wherever the grammar does not quote them, and so are these
# special names
Name
    Identifier
    "this"
    "this:class"
    "this:module"
    "this:private"
    "this:protected"
    "this:public"
    "this:service"
    "this:struct"
    "this:target"
    "super"
    "outer"

# a name that is declared, but never read
VariableName
    Name
    "_"

QualifiedName
    Name
    QualifiedName "." Name

Modifiers
    Modifier
    Modifiers Modifier

Modifier
    "static"
    AccessModifier
    Annotation

AccessModifier
    "public"
    "protected"
    "private"

Annotations
    Annotation
    Annotations Annotation

# the argument list belongs to the annotation only if no whitespace precedes its "("
Annotation
    "@" QualifiedName
    "@" QualifiedName NoWhitespace ArgumentList

ParameterList
    "(" ")"
    "(" Parameters ","-opt ")"

Parameters
    Parameter
    Parameters "," Parameter

Parameter
    TypeExpression Name DefaultValue-opt

DefaultValue
    "=" Expression

ArgumentList
    "(" ")"
    "(" Arguments ","-opt ")"

Arguments
    Argument
    Arguments "," Argument

Argument
    NamedArgument-opt ArgumentExpression

# note: the "_" argument allows functions to specify arguments that they are NOT binding
ArgumentExpression
    "_"
    "<" TypeExpression ">" "_"
    Expression

NamedArgument
    Name "="

# TODO CP trailing comma support (the parser takes none here yet)
TypeParameterList
    "<" TypeParameters-opt ">"

TypeParameters
    TypeParameter
    TypeParameters "," TypeParameter

TypeParameter
    Name TypeParameterConstraint-opt

TypeParameterConstraint
    "extends" ExtendedTypeExpression

TypeParameterTypeList
    "<" TypeExpressionList-opt ">"

# TODO CP trailing comma support (the parser takes none here yet)
TypeExpressionList
    TypeExpressionListElement
    TypeExpressionList "," TypeExpressionListElement

# a type sequence type does not nest: its elements are types
TypeExpressionListElement
    "<" ExtendedTypeExpressions-opt ">"                         # indicates a "type sequence type"
    ExtendedTypeExpression

ExtendedTypeExpressions
    ExtendedTypeExpression
    ExtendedTypeExpressions "," ExtendedTypeExpression

#
# compilation unit
#

# a file holds one type composition; the imports and typedefs that precede it belong to it
CompilationUnit
    CompilationUnitDirectives-opt TypeCompositionStatement

CompilationUnitDirectives
    CompilationUnitDirective
    CompilationUnitDirectives CompilationUnitDirective

CompilationUnitDirective
    ImportStatement
    TypeDefStatement

#
# type compositions
#

# only a module has a qualified name
TypeCompositionStatement
    Modifiers-opt "module" QualifiedName TypeParameterList-opt ParameterList-opt Compositions-opt TypeCompositionBody
    Modifiers-opt Category Name TypeParameterList-opt ParameterList-opt Compositions-opt TypeCompositionBody

Category
    "package"
    "class"
    "interface"
    "service"
    "const"
    "enum"
    "annotation"
    "mixin"

# note: the parser does not read conditional compositions or components, such as an "if" around
#       "import" compositions
Compositions
    Composition
    Compositions Composition

Composition
    "extends" ExtendsList
    "implements" ImplementsList
    "delegates" DelegatesList
    "incorporates" IncorporatesList
    "into" ExtendedTypeExpression
    "import" ImportModifier-opt QualifiedName VersionRequirement-opt ResourceProvider-opt
    "default" "(" Expression ")"

ExtendsList
    ExtendsSingle
    ExtendsList "," ExtendsSingle

ExtendsSingle
    ExtendedTypeExpression ArgumentList-opt

ImplementsList
    ImplementsSingle
    ImplementsList "," ImplementsSingle

ImplementsSingle
    ExtendedTypeExpression

DelegatesList
    DelegatesSingle
    DelegatesList "," DelegatesSingle

DelegatesSingle
    ExtendedTypeExpression "(" Expression ")"

IncorporatesList
    IncorporatesSingle
    IncorporatesList "," IncorporatesSingle

IncorporatesSingle
    "conditional" QualifiedName TypeParameterList ArgumentList-opt
    TypeExpression ArgumentList-opt

ImportModifier
    "embedded"
    "required"
    "desired"
    "optional"

VersionRequirement
    Version VersionOverrides-opt

VersionOverrides
    VersionOverride
    VersionOverrides VersionOverride

VersionOverride
    VersionOverrideVerb Versions

VersionOverrideVerb
    "allow"
    "avoid"
    "prefer"

# TODO CP trailing comma support (the parser takes none here yet)
Versions
    Version
    Versions "," Version

Version
    VersionLiteral

ResourceProvider
    ResourceList-opt "using" NamedTypeExpression

ResourceList
    "inject" "(" ResourceListContents-opt ")"

ResourceListContents
    Resources ","-opt

Resources
    Resource
    Resources "," Resource

Resource
    TypeExpression ResourceFinish

ResourceFinish
    Name
    "_"

# note: EnumBody is only valid (and is not actually optional) for the "enum" category, but that
# check can be deferred to a syntactic or semantic analysis phase
# note: an empty body is rare, but does occur e.g. "package x import ..", and simple classes
# with constructors specified in the type composition e.g. "const Point(Int x, Int y);"
TypeCompositionBody
    "{" EnumBody "}"
    "{" TypeCompositionComponents-opt "}"
    ";"

EnumBody
    EnumList EnumBodyFinish-opt

EnumList
    Enums ","-opt

Enums
    Enum
    Enums "," Enum

EnumBodyFinish
    ";" TypeCompositionComponents-opt

Enum
    Annotations-opt Name TypeParameterTypeList-opt ArgumentList-opt AnonClassBody-opt

TypeCompositionComponents
    TypeCompositionComponent
    TypeCompositionComponents TypeCompositionComponent

TypeCompositionComponent
    AccessModifier-opt TypeDefStatement
    ImportStatement
    TypeCompositionStatement
    PropertyDeclarationStatement
    MethodDeclarationStatement

#
# properties
#

PropertyDeclarationStatement
    PropertyModifiers-opt TypeExpression Name PropertyDeclarationFinish

PropertyModifiers
    PropertyModifier
    PropertyModifiers PropertyModifier

PropertyModifier
    "static"
    PropertyAccessModifier
    Annotation

PropertyAccessModifier
    AccessModifier
    AccessModifier "/" AccessModifier

PropertyDeclarationFinish
    ";"
    PropertyDeclarationInitialValue
    "." Name ParameterList "=" Expression ";"
    "." Name ParameterList StatementBlock PropertyDeclarationInitialValue-opt
    AnonClassBody PropertyDeclarationInitialValue-opt

PropertyDeclarationInitialValue
    "=" Expression ";"

#
# methods
#

MethodDeclarationStatement
    Modifiers-opt TypeParameterList-opt MethodIdentity ParameterList MethodDeclarationFinish

# "assert" names a validator, which checks the state of a newly constructed object
MethodIdentity
    "construct"
    "assert"
    "conditional"-opt ReturnList Name RedundantReturnSpecifier-opt

ReturnList
    "void"
    SingleReturnList
    "(" MultiReturnList ")"

SingleReturnList
    TypeExpression

MultiReturnList
    MultiReturns ","-opt

MultiReturns
    MultiReturn
    MultiReturns "," MultiReturn

MultiReturn
    TypeExpression Name-opt

RedundantReturnSpecifier
    TypeParameterTypeList

# only a constructor has a "finally" block
MethodDeclarationFinish
    ";"
    "=" Expression ";"
    StatementBlock
    StatementBlock "finally" StatementBlock

#
# statements
#

# note: not explicitly spelling out the grammar necessary to avoid the dangling "else" problem, but
#       the approach is identical to C/Java in that the parser greedily looks for an else, causing
#       the else to be associated with the inner-most "if" that is in the parse stack
# note: no "empty statement"
Statement
    TypeCompositionStatement
    PropertyDeclarationStatement        # note: always "static" or "private"
    MethodDeclarationStatement
    VariableDeclaration ";"
    Assignment ";"
    LabeledStatement
    AssertStatement
    BreakStatement
    ContinueStatement
    DoStatement
    ForStatement
    IfStatement
    ImportStatement
    ReturnStatement
    SwitchStatement
    TryStatement
    TypeDefStatement
    UsingStatement
    WhileStatement
    StatementBlock
    Expression ";"    # for parsing purposes (compilation will only allow specific expression forms)

StatementBlock
    "{" Statements-opt "}"

Statements
    Statement
    Statements Statement

# TODO CP trailing comma support in the parenthesized forms (the parser takes none there yet)
VariableDeclaration
    VariableTypeExpression VariableName VariableInitializerFinish-opt
    "(" OptionalDeclarations "," OptionalDeclaration ")" "=" Expression
    "(" OptionalDeclarations "," OptionalDeclaration ")" ":=" Expression

VariableInitializerFinish
    "=" Expression

OptionalDeclarations
    OptionalDeclaration
    OptionalDeclarations "," OptionalDeclaration

# "_" ignores a value
OptionalDeclaration
    Assignable
    VariableTypeExpression Name
    "_"

VariableTypeExpression
    "val"
    "var"
    TypeExpression

Assignment
    Assignee AssignmentOperator Expression

# TODO CP trailing comma support (the parser takes none here yet)
Assignee
    Assignable
    "(" AssignableList "," Assignable ")"

AssignableList
    Assignable
    AssignableList "," Assignable

# Assignable turns out to be just an Expression that meets certain requirements, i.e. one that ends
# with a Name or an ArrayIndexes
Assignable
    Name
    TernaryExpression "." Name
    TernaryExpression ArrayIndexes

AssignmentOperator
    "="                 // straight assignment
    "*="                // multiply-assign
    "/="                // divide-assign
    "%="                // modulo-assign
    "+="                // add-assign
    "-="                // subtract-assign
    "<<="               // shift-left-assign
    ">>="               // shift-right-assign
    ">>>="              // unsigned-shift-right-assign
    "&="                // and-assign
    "&&="               // and-assign (short-circuiting)
    "|="                // or-assign
    "||="               // or-assign (short-circuiting)
    "^="                // xor-assign
    "?:="               // elvis-assign (assigns only if the LVal is null)
    ":="                // conditional assign (RVal must be @Conditional; assigns starting with 2nd tuple field iff expression is true)
    "?="                // assigns only if the RVal is not null (also used in conditional statements e.g. "if" to produce conditional False for Null)

# whitespace is documented here to differentiate from the left hand side type name using ":"+access
LabeledStatement
    Name NoWhitespace ":" Whitespace Statement

AssertStatement
    AssertInstruction ConditionList-opt AssertMessage-opt ";"

AssertInstruction                                 # (when active, what gets thrown)
    "assert"                                      # runtime, IllegalState
    "assert:arg"                                  # runtime, IllegalArgument
    "assert:bounds"                               # runtime, OutOfBounds
    "assert:TODO"                                 # runtime, NotImplemented
    "assert:once"                                 # runtime, Assertion (only tested "the first time")
    "assert:rnd" NoWhitespace "(" Expression ")"  # runtime (sampling), IllegalState
    "assert:test"                                 # test mode (e.g. CI/QC), Assertion
    "assert:debug"                                # debug mode, breakpoint-only (i.e. no throw)

AssertMessage
    "as" Expression

ForStatement
    "for" "(" ForCondition ")" StatementBlock

ForCondition
    VariableInitializationList-opt ";" ConditionList-opt ";" VariableModificationList-opt
    OptionalDeclaration ":" Expression
    "(" OptionalDeclarations "," OptionalDeclaration ","-opt ")" ":" Expression

# TODO CP trailing comma support (the parser takes none here yet)
VariableInitializationList
    VariableInitializer
    VariableInitializationList "," VariableInitializer

VariableInitializer
    OptionalDeclaration "=" Expression
    "(" OptionalDeclarations "," OptionalDeclaration ","-opt ")" "=" Expression

# TODO CP trailing comma support (the parser takes none here yet)
VariableModificationList
    VariableModification
    VariableModificationList "," VariableModification

VariableModification
    Assignment
    Expression    # note: expression must have side-effects (i.e. not a constant)

IfStatement
    "if" "(" ConditionList ","-opt ")" StatementBlock ElseStatement-opt

ElseStatement
    "else" IfStatement
    "else" StatementBlock

DoStatement
    "do" StatementBlock "while" "(" ConditionList ","-opt ")" ";"

WhileStatement
    "while" "(" ConditionList ","-opt ")" StatementBlock

# TODO CP trailing comma support (the parser takes one only where "if", "do" and "while" close the list)
ConditionList
    Condition
    ConditionList "," Condition

Condition
    ConditionalAssignmentCondition
    "!" "(" ConditionalAssignmentCondition ")"
    Expression

ConditionalAssignmentCondition
    OptionalDeclaration ConditionalAssignmentOp Expression
    "(" OptionalDeclarations "," OptionalDeclaration ","-opt ")" ConditionalAssignmentOp Expression

ConditionalAssignmentOp
    ":="
    "?="

ImportStatement
    "import" QualifiedName ImportFinish

ImportFinish
    ";"
    "as" Name ";"
    "." "*" ";"

ReturnStatement
    "return" ReturnValue-opt ";"

ReturnValue
    TupleLiteral
    ExpressionList

SwitchStatement
    "switch" "(" SwitchConditionList-opt ")" "{" SwitchBlocks "}"

# TODO CP trailing comma support (the parser takes none here yet)
SwitchConditionList
    SwitchCondition
    SwitchConditionList "," SwitchCondition

SwitchCondition
    VariableInitializer
    Expression

SwitchBlocks
    SwitchBlock
    SwitchBlocks SwitchBlock

# the SwitchBlockFinish is required unless the SwitchBlock does not complete (e.g. ends with a "throw")
SwitchBlock
    SwitchLabels Statements SwitchBlockFinish-opt

SwitchLabels
    SwitchLabel
    SwitchLabels SwitchLabel

# 1) for a SwitchStatement or SwitchExpression, each "case" expression must be a "runtime constant
#    expression", i.e. the compiler must be able to determine the value, or the value is known to be
#    a runtime constant, e.g. a property constant for a static property).
# 2) for a SwitchStatement or SwitchExpression, a case may specify a list of values, which is
#    semantically identical to having that same number of "case" labels each with one of those
#    values.
# 3) for a SwitchStatement or SwitchExpression with multiple SwitchConditions in the
#    SwitchConditionList or with a single SwitchCondition of a tuple type, each "case" value must be
#    either:
#    (a) a parenthesized list of expressions (a compatible tuple constant), or
#    (b) a constant expression of a compatible tuple type
# 4) each "case" expression may be any of:
#    (a) the type of the corresponding expression (or tuple field value) in the SwitchCondition;
#    (b) a Range of that type; or
#    (c) the wild-card "_" (compiled as the "blackhole" constant)
# 5) a CaseExpressionList of all wild-cards is semantically equivalent to the use of a "default"
#    label, and would predictably conflict with the same if both were specified.
SwitchLabel
    "case" CaseOptionList ":"
    "default" ":"

SwitchBlockFinish
    BreakStatement
    ContinueStatement

BreakStatement
    "break" Name-opt ";"

ContinueStatement
    "continue" Name-opt ";"

# TODO CP trailing comma support (the parser takes none here yet)
CaseOptionList
    CaseOption
    CaseOptionList "," CaseOption

CaseOption
    "(" CaseExpressionList ")"
    SafeCaseExpression

# TODO CP trailing comma support (the parser takes none here yet)
CaseExpressionList
    CaseExpressions "," CaseExpression

CaseExpressions
    CaseExpression
    CaseExpressions "," CaseExpression

CaseExpression
    "_"
    Expression

# parse for "case TernaryExpression:" because Expression parsing looks for a possible trailing ':'
SafeCaseExpression
    "_"
    TernaryExpression

# note: a "try" without a "catch" or a "finally" must have resources, which the compiler checks
TryStatement
    "try" TryResources-opt StatementBlock TryFinish-opt

# note: unlike "using", "try" takes no resource that is just an expression
TryResources
    "(" TryResourceList ")"

TryFinish
    Catches
    Catches-opt "finally" StatementBlock

Catches
    Catch
    Catches Catch

Catch
    "catch" "(" TypeExpression VariableName ")" StatementBlock

TryResourceList
    TryResource
    TryResourceList "," TryResource

TryResource
    VariableTypeExpression VariableName ResourceAssignmentOp Expression
    Assignable ResourceAssignmentOp Expression

ResourceAssignmentOp
    "="
    ConditionalAssignmentOp

UsingStatement
    "using" "(" UsingResources ")" StatementBlock

UsingResources
    UsingResource
    UsingResources "," UsingResource

UsingResource
    TryResource
    Expression                                          # implicitly "val _ = Expression"

TypeDefStatement
    "typedef" ExtendedTypeExpression "as" Name ";"

#
# expressions
#

#   Operator        Description             Level   Associativity
#   --------------  ----------------------  -----   -------------
#   &               reference-of              1
#   ->              lambda
#
#   ++              post-increment            2     left to right
#   --              post-decrement
#   ()              invoke a method
#   []              access array element
#   ?               conditional
#   .               access object member
#   .new            postfix object creation
#   .as             postfix type assertion
#   .is             postfix type comparison
#
#   ++              pre-increment             3     right to left
#   --              pre-decrement
#   +               unary plus
#   -               unary minus
#   !               logical NOT
#   ~               bitwise NOT
#
# REVIEW: could/should this be in (part of) level 2? that would simplify the table and ensure that:
#         (a? : b) === (a ?: b)
#   ?:              conditional elvis         4     right to left
#
#   *               multiplicative            5     left to right
#   /
#   %               (modulo)
#   /%              (divide with remainder)
#
#   +               additive                  6     left to right
#   -
#
#   << >>           bitwise                   7     left to right
#   >>>
#   &
#   ^
#   |
#
#   ..  >..         range/interval            8     left to right
#   ..< >..<        (">" and "<" exclude the end that they touch)
#
#   <-              assignment                9     right to left
#
#   <  <=           relational               10     left to right
#   >  >=
#   <=>             order ("star-trek")
#
#   ==              equality                 11     left to right
#   !=
#
#   &&              conditional AND          12     left to right
#
#   ^^              conditional XOR          13     left to right
#   ||              conditional OR
#
#   ? :             conditional ternary      14     right to left
#
#   :               conditional ELSE         15     right to left

Expression
    ElseExpression

ElseExpression
    TernaryExpression
    TernaryExpression ":" ElseExpression

# whitespace is documented here to differentiate from the conditional expression of the form "e?"
TernaryExpression
    OrExpression
    OrExpression Whitespace "?" TernaryExpression ":" TernaryExpression

OrExpression
    AndExpression
    OrExpression "||" AndExpression
    OrExpression "^^" AndExpression

AndExpression
    EqualityExpression
    AndExpression "&&" EqualityExpression

EqualityExpression
    RelationalExpression
    EqualityExpression "==" RelationalExpression
    EqualityExpression "!=" RelationalExpression

RelationalExpression
    AssignmentExpression
    AssignmentExpression "<=>" AssignmentExpression
    RelationalExpression "<"   AssignmentExpression
    RelationalExpression "<="  AssignmentExpression
    RelationalExpression ">"   AssignmentExpression
    RelationalExpression ">="  AssignmentExpression

AssignmentExpression
    RangeExpression
    RangeExpression "<-" AssignmentExpression

RangeExpression
    BitwiseExpression
    RangeExpression ".."   BitwiseExpression
    RangeExpression ">.."  BitwiseExpression
    RangeExpression "..<"  BitwiseExpression
    RangeExpression ">..<" BitwiseExpression

BitwiseExpression
    AdditiveExpression
    BitwiseExpression "<<"  AdditiveExpression
    BitwiseExpression ">>"  AdditiveExpression
    BitwiseExpression ">>>" AdditiveExpression
    BitwiseExpression "&"   AdditiveExpression
    BitwiseExpression "^"   AdditiveExpression
    BitwiseExpression "|"   AdditiveExpression

AdditiveExpression
    MultiplicativeExpression
    AdditiveExpression "+" MultiplicativeExpression
    AdditiveExpression "-" MultiplicativeExpression

MultiplicativeExpression
    ElvisExpression
    MultiplicativeExpression "*"  ElvisExpression
    MultiplicativeExpression "/"  ElvisExpression
    MultiplicativeExpression "%"  ElvisExpression
    MultiplicativeExpression "/%" ElvisExpression

ElvisExpression
    PrefixExpression
    PrefixExpression "?:" ElvisExpression

PrefixExpression
    PostfixExpression
    "++" PrefixExpression
    "--" PrefixExpression
    "+" PrefixExpression
    "-" PrefixExpression
    "!" PrefixExpression
    "~" PrefixExpression

# see comment on primary expression to understand why type parameter list needs to be parsed as part
# of name
PostfixExpression
    PrimaryExpression
    PostfixExpression "++"
    PostfixExpression "--"
    PostfixExpression ArgumentList
    PostfixExpression AsyncArgumentList
    PostfixExpression ArrayDims             # TODO REVIEW - is this correct? (does it imply that the expression is a type expression?)
    PostfixExpression ArrayIndexes
    PostfixExpression NoWhitespace "?"
    PostfixExpression "." "&"-opt DotNameFinish
    PostfixExpression "." "&" "new"
    PostfixExpression "." "new" NewFinish
    PostfixExpression "." "as" "(" ExtendedTypeExpression ")"
    PostfixExpression "." "is" "(" ExtendedTypeExpression ")"

AsyncArgumentList
    "^(" ")"
    "^(" Arguments ","-opt ")"

ArrayDims
    "[" DimIndicators-opt "]"

# TODO CP trailing comma support (the parser takes none here yet)
DimIndicators
    DimIndicator
    DimIndicators "," DimIndicator

DimIndicator
    "?"

ArrayIndexes
    "[" ExpressionList "]"

# TODO CP trailing comma support (the parser takes one only in tuple and collection literals)
ExpressionList
    Expression
    ExpressionList "," Expression

DotNameFinish
    Name TypeParameterTypeList-opt
    "default"

# the arguments are optional only after an array type, as in "new String[]"; the sizes of an array
# follow its type, as in "new Int[size](i -> 0)", and are not part of the TypeExpression
NewFinish
    TypeExpression NewArguments-opt AnonClassBody-opt
    ArgumentList

NewArguments
    ArrayIndexes ArgumentList-opt
    ArgumentList

# Note: A parenthesized Expression, a TupleLiteral, and a LambdaExpression share a parse path
# Note: The use of QualifiedName instead of a simple Name here (which would be logical and even
#       expected since PostfixExpression takes care of the ".Name.Name" etc. suffix parsing) is
#       used to capture the case where the expression is a type expression containing type
#       parameters, and which the opening '<' of the type parameters would be parsed by the
#       RelationalExpression rule if we miss handling it here. Unfortunately, that means that the
#       TypeParameterList is parsed speculatively if the '<' opening token is encountered after
#       a name, because it could (might/will occasionally) still be a "less than sign" and not a
#       parametized type.
# Note: An expression that starts with "function", "immutable" or an annotation is a type.
PrimaryExpression
    "(" ExtendedExpression ")"
    "new" NewFinish
    "&"-opt "construct"-opt QualifiedName NoAutoNarrowModifier-opt TypeParameterTypeList-opt
    StatementExpression
    SwitchExpression
    LambdaExpression
    "_"
    Literal
    FunctionTypeExpression
    "immutable" PrefixTypeExpression
    Annotation PrefixTypeExpression

# in parentheses, the parser also reads the types that only an ExtendedTypeExpression allows, such
# as "(private Node)"
ExtendedExpression
    Expression
    ExtendedTypeExpression

AnonClassBody
    "{" TypeCompositionComponents-opt "}"

# a "block expression" is a lambda with an implicit "()->" preamble and with an implicit "()"
# trailing invocation, i.e. it is a block of statements that executes, and at the end, it must
# return a value (unlike a "naked" lambda, it can not just be an expression)
StatementExpression
    StatementBlock                              # a "block expression"
    "throw" TernaryExpression                   # non-completing
    "TODO" TodoFinish-opt                       # non-completing
    AlwaysAssertInstruction AssertMessage-opt   # non-completing

AlwaysAssertInstruction
    "assert"                                    # runtime, IllegalState
    "assert:arg"                                # runtime, IllegalArgument
    "assert:bounds"                             # runtime, OutOfBounds
    "assert:TODO"                               # runtime, NotImplemented

SwitchExpression
    "switch" "(" SwitchConditionList-opt ")" "{" SwitchExpressionBlocks "}"

SwitchExpressionBlocks
    SwitchExpressionBlock
    SwitchExpressionBlocks SwitchExpressionBlock

SwitchExpressionBlock
    SwitchLabels Expression ";"

LambdaExpression
    LambdaInputs "->" LambdaBody

LambdaInputs
    LambdaParameterName
    LambdaInferredList
    LambdaParameterList

LambdaInferredList
    "(" ")"
    "(" LambdaParameterNames ","-opt ")"

LambdaParameterNames
    LambdaParameterName
    LambdaParameterNames "," LambdaParameterName

LambdaParameterList
    "(" LambdaParameters ","-opt ")"

LambdaParameters
    LambdaParameter
    LambdaParameters "," LambdaParameter

LambdaParameter
    TypeExpression LambdaParameterName

LambdaParameterName
    "_"
    Name

LambdaBody
    Expression
    StatementBlock

# the line form ends the statement: the parser acts as if a ";" followed it
TodoFinish
    InputCharacter-not-"(" InputCharacters LineTerminator
    NoWhitespace "(" Expression-opt ")"

Literal
    TypedNumericLiteral
    IntLiteral                                                  # defined in language spec
    FPDecimalLiteral                                            # defined in language spec
    FPBinaryLiteral                                             # defined in language spec
    CharLiteral                                                 # defined in language spec
    StringLiteral
    BinaryLiteral
    TupleLiteral
    CollectionLiteral
    MapLiteral
    VersionLiteral
    DateLiteral
    TimeOfDayLiteral
    TimeLiteral
    TimeZoneLiteral
    DurationLiteral
    PathLiteral
    FileLiteral
    DirectoryLiteral
    FileStoreLiteral

TypedNumericLiteral
    IntTypeName NoWhitespace ":" NoWhitespace IntLiteral
    FPTypeName NoWhitespace ":" NoWhitespace FPLiteral

FPLiteral
    IntLiteral
    FPDecimalLiteral
    FPBinaryLiteral

IntTypeName
    "Bit"
    "Nibble"
    "Int"
    "Int8"
    "Int16"
    "Int32"
    "Int64"
    "Int128"
    "IntN"
    "Byte"
    "UInt"
    "UInt8"
    "UInt16"
    "UInt32"
    "UInt64"
    "UInt128"
    "UIntN"

FPTypeName
    "Dec"
    "Dec32"
    "Dec64"
    "Dec128"
    "DecN"
    "Float8e4"
    "Float8e5"
    "BFloat16"
    "Float16"
    "Float"
    "Float32"
    "Double"
    "Float64"
    "Float128"
    "FloatN"

StringLiteral
    '"' CharacterString-opt '"'
    '$"' CharacterString-opt '"'
    "\|" FreeformLiteral
    "$|" FreeformLiteral
    "$" NoWhitespace File                                       # value is String contents of file

FreeformLiteral
    FreeformChars LineTerminator FreeformLines-opt

FreeformLines
    FreeformLine
    FreeformLines FreeformLine

FreeformLine
    Whitespace-opt "|" FreeformChars LineTerminator

FreeformChars
    FreeformChar
    FreeformChars FreeformChar

FreeformChar
    InputCharacter-not-LineTerminator

BinaryLiteral
    "#" NoWhitespace Hexits                                     # "Hexits" defined in language spec
    "#|" FreeformLiteral                                        # containing only Hexits and whitespace
    "#" NoWhitespace File                                       # file to include as binary data

# a single expression in parentheses is a tuple only if a comma follows it
TupleLiteral
    "(" ","-opt ")"                                             # the empty Tuple
    "(" Expression "," ")"
    "(" Expression "," ExpressionList ","-opt ")"               # implicit type is Tuple
    "Tuple" TypeParameterTypeList-opt NoWhitespace ":" "(" ExpressionList-opt ")"

# the type of a typed collection literal must be Collection, Set, List, or Array
CollectionLiteral
    "[" CollectionContents-opt "]"                                  # compile/runtime type is Array
    TypeExpression NoWhitespace ":" "[" CollectionContents-opt "]"

CollectionContents
    ExpressionList ","-opt

MapLiteral
    "[" EntryList "]"                                           # compile/runtime type is Map
    TypeExpression NoWhitespace ":" "[" EntryList-opt "]"       # type must be Map

EntryList
    Entries ","-opt

Entries
    Entry
    Entries "," Entry

Entry
    Expression "=" Expression

VersionLiteral
    "Version:" NoWhitespace VersionString
    "v:" NoWhitespace VersionString

VersionString
    NonGASuffix
    VersionNumbers NoWhitespace VersionFinish-opt NoWhitespace Build-opt

VersionNumbers
    DigitsNoUnderscores
    VersionNumbers NoWhitespace "." NoWhitespace DigitsNoUnderscores

VersionFinish
    "-" NoWhitespace NonGASuffix
    "." NoWhitespace NonGASuffix
    NonGASuffix

NonGASuffix
    NonGAPrefix NoWhitespace NonGAVersion-opt

NonGAVersion
    "-" NoWhitespace DigitsNoUnderscores
    "." NoWhitespace DigitsNoUnderscores
    DigitsNoUnderscores

Build
    "+" NoWhitespace BuildChars

BuildChars
    BuildChar
    BuildChars BuildChar

BuildChar
    "0".."9"
    "A".."Z"
    "a".."z"
    "-"
    "."

NonGAPrefix         # note: not (!!!) case sensitive
    "dev"           # developer build (default compiler stamp)
    "ci"            # continuous integration build (automated build, automated test)
    "qc"            # build selected for internal Quality Control
    "alpha"         # build selected for external alpha test (pre-release)
    "beta"          # build selected for external beta test (pre-release)
    "rc"            # build selected as a release candidate (pre-release; GA pending)

DateLiteral
    "Date:" Digit Digit Digit Digit "-" Digit Digit "-" Digit Digit         # NoWhitespace

TimeOfDayLiteral
    "TimeOfDay:" Digit Digit ":" Digit Digit Seconds-opt                    # NoWhitespace

Seconds
     ":" Digit Digit SecondsFraction-opt                                    # NoWhitespace

SecondsFraction
     "." NoWhitespace Digits

# with NoWhitespace
TimeLiteral
    "Time:" Digit Digit Digit Digit "-" Digit Digit "-" Digit Digit "T" Digit Digit ":" Digit Digit Seconds-opt TimeZone-opt

TimeZoneLiteral
    "TimeZone:" NoWhitespace TimeZone

TimeZone
    "Z"
    "+" NoWhitespace Digit NoWhitespace Digit NoWhitespace MinutesOffset-opt
    "-" NoWhitespace Digit NoWhitespace Digit NoWhitespace MinutesOffset-opt

MinutesOffset
    ":" NoWhitespace Digit NoWhitespace Digit

# using ISO 8601 "PnYnMnDTnHnMnS" format, with NoWhitespace
DurationLiteral
    "Duration:P" YearsDuration-opt MonthsDuration-opt DaysDuration-opt TimeDuration-opt

TimeDuration
     "T" NoWhitespace HoursDuration-opt NoWhitespace MinutesDuration-opt NoWhitespace SecondsDuration-opt

YearsDuration
    DigitsNoUnderscores NoWhitespace "Y"

MonthsDuration
    DigitsNoUnderscores NoWhitespace "M"

DaysDuration
    DigitsNoUnderscores NoWhitespace "D"

HoursDuration
    DigitsNoUnderscores NoWhitespace "H"

MinutesDuration
    DigitsNoUnderscores NoWhitespace "M"

SecondsDuration
    DigitsNoUnderscores NoWhitespace "S"

# whitespace may follow the ":" of a typed path, file, directory or file store literal
PathLiteral
    "Path" NoWhitespace ":" Dir NoWhitespace PathName-opt

FileLiteral
    "File" NoWhitespace ":" File
    File

DirectoryLiteral
    "Directory" NoWhitespace ":" Dir
    Dir

FileStoreLiteral
    "FileStore" NoWhitespace ":" Dir NoWhitespace PathName-opt

# Dir and File paths are not intended to support all possible directory and file names -- just the
# ones likely to actually occur in the real world; names in a File are NOT permitted to end
# with a dot, contain 2 dots in a row, contain spaces, etc.
File
    Dir NoWhitespace PathName

Dir
    "/" NoWhitespace DirElements-opt
    "./" NoWhitespace DirElements-opt
    "../" NoWhitespace DirElements-opt

DirElements
    DirElement
    DirElements NoWhitespace DirElement

DirElement
    "./"
    "../"
    PathName NoWhitespace "/"

PathName
    "."-opt NoWhitespace PathNameParts          # allows UNIX-style hidden files, e.g. ".gitignore"

PathNameParts
    PathNamePart
    PathNameParts NoWhitespace PathNameSpecial NoWhitespace PathNamePart

# a keyword is a name in a path, except "TODO"
PathNamePart
    IdentifierTrails

PathNameSpecial
    "."
    "-"

IdentifierTrails
    IdentifierTrail
    IdentifierTrails IdentifierTrail

IdentifierTrail
    # defined by the Ecstasy spec as Unicode categories Lu Ll Lt Lm Lo Mn Mc Me Nd Nl No Sc plus U+005F

#
# types
#

TypeExpression
    IntersectingTypeExpression

# the extended form also allows the types that name a kind of class or a view of an object, e.g.
# "const", "struct Point" or "private Node"
ExtendedTypeExpression
    ExtendedIntersectingTypeExpression

# '+' creates an intersection of two types; '-' creates a difference of two types
IntersectingTypeExpression
    UnionedTypeExpression
    IntersectingTypeExpression "+" UnionedTypeExpression
    IntersectingTypeExpression "-" UnionedTypeExpression

ExtendedIntersectingTypeExpression
    ExtendedUnionedTypeExpression
    ExtendedIntersectingTypeExpression "+" ExtendedUnionedTypeExpression
    ExtendedIntersectingTypeExpression "-" ExtendedUnionedTypeExpression

UnionedTypeExpression
    PrefixTypeExpression
    UnionedTypeExpression "|" PrefixTypeExpression

ExtendedUnionedTypeExpression
    ExtendedPrefixTypeExpression
    ExtendedUnionedTypeExpression "|" ExtendedPrefixTypeExpression

PrefixTypeExpression
    PostfixTypeExpression
    "immutable" PrefixTypeExpression
    Annotation PrefixTypeExpression

# a lone "immutable" is followed by one of "as", ")", ">", ",", "|", "+" or "-"
ExtendedPrefixTypeExpression
    ExtendedPostfixTypeExpression
    "immutable" ExtendedPrefixTypeExpression
    Annotation ExtendedPrefixTypeExpression
    "immutable"
    "const"
    "enum"
    "module"
    "package"
    "service"
    "class"

# the sizes of an array, as in "Int[5]", are not part of the type; see NewFinish
PostfixTypeExpression
    PrimaryTypeExpression
    PostfixTypeExpression NoWhitespace "?"
    PostfixTypeExpression ArrayDims

ExtendedPostfixTypeExpression
    ExtendedPrimaryTypeExpression
    ExtendedPostfixTypeExpression NoWhitespace "?"
    ExtendedPostfixTypeExpression ArrayDims

PrimaryTypeExpression
    "(" ExtendedTypeExpression ")"
    NamedTypeExpression
    FunctionTypeExpression
    "_"

ExtendedPrimaryTypeExpression
    PrimaryTypeExpression
    TypeAccessModifier NamedTypeExpression

TypeAccessModifier
    "struct"
    AccessModifier

NamedTypeExpression
    NamedTypeExpressionPart
    NamedTypeExpression "." NamedTypeExpressionPart

NamedTypeExpressionPart
    QualifiedName NoAutoNarrowModifier-opt TypeParameterTypeList-opt

NoAutoNarrowModifier
    NoWhitespace "!"

# Note: in the case that the name precedes the ParameterTypeList, as in
#       "function Boolean process(Element)", the token stream is re-ordered such that the name is
#       deposited into the stream after the ParameterTypeList, and is not consumed by this
#       construction
FunctionTypeExpression
    "function" "conditional"-opt ReturnList ParameterTypeList

ParameterTypeList
    "(" ExtendedTypeExpressions-opt ")"
