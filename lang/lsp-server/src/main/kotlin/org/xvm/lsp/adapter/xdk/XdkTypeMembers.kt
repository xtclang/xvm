package org.xvm.lsp.adapter.xdk

import org.xvm.api.EmbeddingSupport
import org.xvm.asm.ClassStructure
import org.xvm.asm.Component
import org.xvm.asm.Constant
import org.xvm.asm.ConstantPool
import org.xvm.asm.Constants.Access
import org.xvm.asm.Constants.ECSTASY_MODULE
import org.xvm.asm.ErrorList
import org.xvm.asm.ModuleStructure
import org.xvm.asm.constants.AccessTypeConstant
import org.xvm.asm.constants.ClassConstant
import org.xvm.asm.constants.IdentityConstant
import org.xvm.asm.constants.MethodConstant
import org.xvm.asm.constants.MethodInfo
import org.xvm.asm.constants.ModuleConstant
import org.xvm.asm.constants.ParameterizedTypeConstant
import org.xvm.asm.constants.PropertyConstant
import org.xvm.asm.constants.PropertyInfo
import org.xvm.asm.constants.PseudoConstant
import org.xvm.asm.constants.TerminalTypeConstant
import org.xvm.asm.constants.TypeConstant
import org.xvm.asm.constants.TypeParameterConstant
import org.xvm.asm.constants.UnionTypeConstant
import org.xvm.compiler.Source
import org.xvm.lsp.model.Diagnostic
import org.xvm.lsp.model.SymbolInfo
import org.xvm.lsp.util.ExecutionTrace

/** A type's members, as [XdkAdapter.typeMembersAsync] answers them: text, which holds no compiler object. */
internal sealed interface XdkTypeMembers {
    /**
     * The members of the type named [type], in the module-colon form, as the compiler's type information has them at
     * the access asked for, its own and those it takes from the types it extends, implements or incorporates, in the
     * order: type parameters, properties, constructors, methods, functions, each by name.
     */
    data class Members(
        val type: String,
        val origin: XdkModuleOrigin,
        val members: List<XdkTypeMember>,
    ) : XdkTypeMembers

    /** A workspace module that does not compile now, with the problems that its compile reports. */
    data class NotCompiled(
        val diagnostics: List<Diagnostic>,
    ) : XdkTypeMembers

    /** A type whose members the server does not show, and why. */
    data class Unavailable(
        val reason: String,
    ) : XdkTypeMembers

    companion object {
        /**
         * The source of a module that only imports [module], whose compile gives [of] the module as the compiler prepares
         * the modules that one imports: copies of the attempt's own, linked, with what the type system starts from. The
         * core library is imported by every module.
         */
        fun importing(module: String): Source {
            val import = if (module == ECSTASY_MODULE) "" else "package imported import $module;"
            return Source("module $IMPORTING { $import }", IMPORTING)
        }

        /**
         * The members of the type at [path] in the module [name], its classes' names from the module down, at private
         * access, which shows a type's own private and protected members too, or at public access; [Unavailable] when no
         * class is at the path, or the compiler cannot work out the type's information. Runs on the compiler's worker;
         * [compilation] is that of the module that imports it ([importing]), and [heard] what it reported.
         */
        fun of(
            compilation: EmbeddingSupport.Compilation,
            name: String,
            path: List<String>,
            private: Boolean,
            origin: XdkModuleOrigin,
            heard: ErrorList,
        ): XdkTypeMembers {
            val module =
                compilation
                    .module()
                    ?.fileStructure
                    ?.children()
                    ?.filterIsInstance<ModuleStructure>()
                    ?.firstOrNull { it.name == name }
                    ?.fingerprintOrigin
                    ?: return Unavailable("The compiler cannot import the module $name: ${heard.errors.firstOrNull()?.messageText}")
            val named = checkNotNull(SymbolInfo.qualified(name, path))
            val structure =
                path.fold<String, Component?>(module) { holder, name -> holder?.getChild(name) } as? ClassStructure
                    ?: return Unavailable("`${path.joinToString(".")}` is not a type of the module $name.")
            return ConstantPool.withPool(module.constantPool).use {
                val errors = ErrorList(MAX_ERRORS)
                val info =
                    ExecutionTrace.api("TypeConstant.ensureTypeInfo(type-members)", named) {
                        structure.formalType.ensureAccess(if (private) Access.PRIVATE else Access.PUBLIC).ensureTypeInfo(errors)
                    }
                if (errors.hasSeriousErrors()) {
                    Unavailable("The compiler cannot work out the members of $named: ${errors.errors.first().messageText}")
                } else {
                    val own = structure.identityConstant
                    val properties =
                        info.properties.values
                            .filter { topLevel(it.identity) }
                            .map { member(it, own) }
                    val methods =
                        info.methods.values
                            .filter { topLevel(it.identity) && !it.isValidator && !it.isCapped }
                            .map { member(it, own) }
                    Members(named, origin, (properties + methods).sortedWith(compareBy(XdkTypeMember::kind, XdkTypeMember::name)))
                }
            }
        }

        /** Whether [identity] is a member of a type, not of one of its methods or properties, as an accessor or a lambda is. */
        private fun topLevel(identity: IdentityConstant): Boolean =
            identity.namespace.let {
                it !is MethodConstant &&
                    it !is PropertyConstant
            }

        private fun member(
            property: PropertyInfo,
            own: IdentityConstant,
        ): XdkTypeMember {
            val from = property.head.identity.namespace
            return XdkTypeMember(
                property.name,
                if (property.isFormalType) XdkTypeMember.Kind.TYPE_PARAMETER else XdkTypeMember.Kind.PROPERTY,
                if (property.isFormalType) property.name else "${Spelling(own.moduleConstant).of(property.type)} ${property.name}",
                qualified(from),
                from != own,
                property.refAccess.KEYWORD,
                property.isAbstract,
            )
        }

        private fun member(
            method: MethodInfo,
            own: IdentityConstant,
        ): XdkTypeMember {
            val from = method.head.identity.namespace
            return XdkTypeMember(
                method.signature.name,
                when {
                    method.isConstructor -> XdkTypeMember.Kind.CONSTRUCTOR
                    method.isFunction -> XdkTypeMember.Kind.FUNCTION
                    else -> XdkTypeMember.Kind.METHOD
                },
                signature(method, own.moduleConstant),
                qualified(from),
                from != own,
                method.access.KEYWORD,
                method.isAbstract,
            )
        }

        /**
         * [method]'s signature as Ecstasy declares it, for a type of [module], with the types as that type resolves them:
         * its type parameters, `conditional`, its returns, its name and its parameters with their names, as
         * `<CompileType> Boolean equals(CompileType value1, CompileType value2)`, and ` = …` after one that has a default.
         * The parameters' names are its declaration's, which a method without one, as a synthetic one may be, leaves out.
         */
        private fun signature(
            method: MethodInfo,
            module: ModuleConstant,
        ): String {
            val signature = method.signature
            val declaration = method.head.methodStructure
            val typeCount = declaration?.typeParamCount ?: 0
            val formals =
                declaration
                    ?.params
                    ?.take(typeCount)
                    ?.mapNotNull { parameter ->
                        parameter.name?.let { parameter.asTypeParameterConstant(declaration.identityConstant) to it }
                    }?.toMap()
                    .orEmpty()
            val spelling = Spelling(module, formals)
            val typeParameters =
                signature.params.take(typeCount).zip(formals.values).map { (type, name) ->
                    // Object, which bounds every type, is left out, as a declaration leaves it out
                    type.paramTypes
                        .singleOrNull()
                        ?.let(spelling::of)
                        ?.takeIf { it != "Object" }
                        ?.let { "$name extends $it" }
                        ?: name
                }
            val parameters =
                signature.params.drop(typeCount).mapIndexed { index, type ->
                    val parameter = declaration?.params?.getOrNull(typeCount + index)
                    listOfNotNull(spelling.of(type), parameter?.name, "= …".takeIf { parameter?.hasDefaultValue() == true })
                        .joinToString(" ")
                }
            val conditional = declaration?.isConditionalReturn == true
            val returns = signature.returns.drop(if (conditional) 1 else 0).map(spelling::of)
            return buildString {
                if (typeParameters.isNotEmpty()) append(typeParameters.joinToString(", ", "<", "> "))
                if (conditional) append("conditional ")
                if (!method.isConstructor) append(returnList(returns)).append(' ')
                append(signature.name).append(parameters.joinToString(", ", "(", ")"))
            }
        }

        /** How the members of a type of [module] spell types; [formals] names the type parameters of a method's own. */
        private class Spelling(
            private val module: ModuleConstant,
            private val formals: Map<TypeParameterConstant, String> = emptyMap(),
        ) {
            /**
             * [type] as Ecstasy source spells it, for reading: a class by its [name]; `this` and the other auto-narrowing
             * types by the class that declares them; a type parameter by its name; a function's type as [function]; a
             * nullable type, and any other made of types ([spelled]), from its parts; the compiler's own spelling for the rest.
             */
            fun of(type: TypeConstant): String =
                when {
                    type is AccessTypeConstant -> of(type.underlyingType)
                    type is UnionTypeConstant && type.isNullable -> "${of(type.removeNullable())}?"
                    type is TerminalTypeConstant -> terminal(type)
                    else -> function(type) ?: type.spelled(::of) ?: type.valueString
                }

            private fun terminal(type: TerminalTypeConstant): String =
                when (val identity = type.definingConstant) {
                    is TypeParameterConstant -> formals[identity] ?: identity.name
                    is PropertyConstant -> identity.name
                    is ClassConstant -> name(identity)
                    is PseudoConstant -> (identity.declarationLevelClass as? ClassConstant)?.let(::name) ?: type.valueString
                    else -> type.valueString
                }

            /**
             * [type] as source spells a function's type, `function Boolean(Element)`, when it is `Function` of the tuples
             * of its parameters and returns; null for any other.
             */
            private fun function(type: TypeConstant): String? {
                val (parameters, returns) =
                    (type as? ParameterizedTypeConstant)
                        ?.takeIf { it.underlyingType.definingConstant == it.constantPool.typeFunction().definingConstant }
                        ?.paramTypes
                        ?.takeIf { it.size == 2 && it.all(TypeConstant::isTuple) }
                        ?: return null
                return "function ${returnList(returns.paramTypes.map(::of))}(${parameters.paramTypes.joinToString(transform = ::of)})"
            }

            /**
             * [identity]'s name where every module imports it, as `Map`; its path in [module], as `Order.Line`, for a class
             * of that; and its qualified name, as `ecstasy:maps.HasherMap`, for one of another module.
             */
            private fun name(identity: ClassConstant): String =
                when {
                    identity.constantPool.getImplicitlyImportedIdentity(identity.name) == identity -> identity.name
                    identity.moduleConstant == module -> identity.pathString
                    else -> qualified(identity)
                }
        }

        /** [type], a module, package or class, in the module-colon form, as `ecstasy:collections.Collection`. */
        private fun qualified(type: IdentityConstant): String =
            checkNotNull(
                SymbolInfo.qualified(
                    type.moduleConstant.name,
                    generateSequence(type) { it.parentConstant }
                        .takeWhile { it.format != Constant.Format.Module }
                        .map { it.name }
                        .toList()
                        .asReversed(),
                ),
            )

        private const val MAX_ERRORS = 10

        /** The name of the module that only imports another; no file holds it. */
        private const val IMPORTING = "typeMembersImport"
    }
}

/**
 * One member of a type: its [name], [kind] and [signature], as the compiler writes a method's (`Boolean contains(Key)`)
 * or a property's type and name (`Int size`); [from], the type, in the module-colon form, whose body of it the type
 * uses, which is the type itself for one it declares or overrides; whether that is another type, [inherited]; its
 * [access]; and whether it is [abstract], declared without a body that the type has.
 */
internal data class XdkTypeMember(
    val name: String,
    val kind: Kind,
    val signature: String,
    val from: String,
    val inherited: Boolean,
    val access: String,
    val abstract: Boolean,
) {
    /** The kinds of member, in the order that a member list gives them. */
    enum class Kind {
        TYPE_PARAMETER,
        PROPERTY,
        CONSTRUCTOR,
        METHOD,
        FUNCTION,
    }
}
