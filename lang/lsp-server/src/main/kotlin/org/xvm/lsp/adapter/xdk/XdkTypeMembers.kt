package org.xvm.lsp.adapter.xdk

import org.xvm.asm.ClassStructure
import org.xvm.asm.Component
import org.xvm.asm.Constant
import org.xvm.asm.ConstantPool
import org.xvm.asm.Constants.Access
import org.xvm.asm.ErrorList
import org.xvm.asm.FileStructure
import org.xvm.asm.constants.AccessTypeConstant
import org.xvm.asm.constants.ClassConstant
import org.xvm.asm.constants.DifferenceTypeConstant
import org.xvm.asm.constants.IdentityConstant
import org.xvm.asm.constants.ImmutableTypeConstant
import org.xvm.asm.constants.IntersectionTypeConstant
import org.xvm.asm.constants.MethodConstant
import org.xvm.asm.constants.MethodInfo
import org.xvm.asm.constants.ParameterizedTypeConstant
import org.xvm.asm.constants.PropertyConstant
import org.xvm.asm.constants.PropertyInfo
import org.xvm.asm.constants.PseudoConstant
import org.xvm.asm.constants.TerminalTypeConstant
import org.xvm.asm.constants.TypeConstant
import org.xvm.asm.constants.TypeParameterConstant
import org.xvm.asm.constants.UnionTypeConstant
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
         * The members of the type at [path] in [file]'s module, its classes' names from the module down, at private
         * access, which shows a type's own private and protected members too, or at public access; [Unavailable] when no
         * class is at the path, or the compiler cannot work out the type's information. Runs on the compiler's worker,
         * with [file] linked to the modules it imports.
         */
        fun of(
            file: FileStructure,
            path: List<String>,
            private: Boolean,
            origin: XdkModuleOrigin,
        ): XdkTypeMembers {
            val module = file.module
            val named = checkNotNull(SymbolInfo.qualified(module.name, path))
            val structure =
                path.fold<String, Component?>(module) { holder, name -> holder?.getChild(name) } as? ClassStructure
                    ?: return Unavailable("`${path.joinToString(".")}` is not a type of the module ${module.name}.")
            return ConstantPool.withPool(file.constantPool).use {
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
                if (property.isFormalType) property.name else "${display(property.type, emptyMap())} ${property.name}",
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
                signature(method),
                qualified(from),
                from != own,
                method.access.KEYWORD,
                method.isAbstract,
            )
        }

        /**
         * [method]'s signature as Ecstasy declares it, with the types as the type that has it resolves them: its type
         * parameters, `conditional`, its returns, its name and its parameters with their names, as
         * `<CompileType> Boolean equals(CompileType value1, CompileType value2)`; the parameters' names are its
         * declaration's, which a method without one, as a synthetic one may be, leaves out.
         */
        private fun signature(method: MethodInfo): String {
            val signature = method.signature
            val declaration = method.head.methodStructure
            val typeCount = declaration?.typeParamCount ?: 0
            val names = declaration?.params?.map { it.name }.orEmpty()
            val formals =
                declaration
                    ?.params
                    ?.take(typeCount)
                    ?.mapNotNull { parameter ->
                        parameter.name?.let { parameter.asTypeParameterConstant(declaration.identityConstant) to it }
                    }?.toMap()
                    .orEmpty()
            val typeParameters =
                signature.params.take(typeCount).zip(formals.values).map { (type, name) ->
                    // Object, which bounds every type, is left out, as a declaration leaves it out
                    val constraint = type.paramTypes.singleOrNull()?.let { display(it, formals) }
                    if (constraint == null || constraint == "Object") name else "$name extends $constraint"
                }
            val parameters =
                signature.params.drop(typeCount).mapIndexed { index, type ->
                    listOfNotNull(display(type, formals), names.getOrNull(typeCount + index)).joinToString(" ")
                }
            val conditional = declaration?.isConditionalReturn == true
            val returns = signature.returns.drop(if (conditional) 1 else 0).map { display(it, formals) }
            val result =
                when (returns.size) {
                    0 -> "void"
                    1 -> returns.single()
                    else -> returns.joinToString(", ", "(", ")")
                }
            return buildString {
                if (typeParameters.isNotEmpty()) append(typeParameters.joinToString(", ", "<", "> "))
                if (conditional) append("conditional ")
                if (!method.isConstructor) append(result).append(' ')
                append(signature.name).append(parameters.joinToString(", ", "(", ")"))
            }
        }

        /**
         * [type] as Ecstasy source spells it, for reading: a class by its name, or by its path in its module when every
         * module does not import it; `this` and the other auto-narrowing types by the class that declares them; a type
         * parameter by its name, one of a method's by [formals]; a parameterized, immutable, nullable, union,
         * intersection or difference type from its parts; the compiler's own spelling for any other.
         */
        private fun display(
            type: TypeConstant,
            formals: Map<TypeParameterConstant, String>,
        ): String =
            when (type) {
                is ParameterizedTypeConstant -> {
                    functionType(type, formals)
                        ?: (display(type.underlyingType, formals) + type.paramTypes.joinToString(", ", "<", ">") { display(it, formals) })
                }

                is ImmutableTypeConstant -> {
                    "immutable ${display(type.underlyingType, formals)}"
                }

                is AccessTypeConstant -> {
                    display(type.underlyingType, formals)
                }

                is UnionTypeConstant -> {
                    if (type.isNullable) {
                        "${display(type.removeNullable(), formals)}?"
                    } else {
                        "${display(type.underlyingType, formals)} | ${display(type.underlyingType2, formals)}"
                    }
                }

                is IntersectionTypeConstant -> {
                    "${display(type.underlyingType, formals)} + ${display(type.underlyingType2, formals)}"
                }

                is DifferenceTypeConstant -> {
                    "${display(type.underlyingType, formals)} - ${display(type.underlyingType2, formals)}"
                }

                is TerminalTypeConstant -> {
                    when (val identity = type.definingConstant) {
                        is TypeParameterConstant -> formals[identity] ?: identity.name
                        is PropertyConstant -> identity.name
                        is ClassConstant -> className(identity)
                        is PseudoConstant -> (identity.declarationLevelClass as? ClassConstant)?.let(::className) ?: type.valueString
                        else -> type.valueString
                    }
                }

                else -> {
                    type.valueString
                }
            }

        /**
         * [type] as Ecstasy source spells a function's type, `function Boolean(Element)`, when it is `Function` of the
         * tuples of its parameters and returns; null for any other.
         */
        private fun functionType(
            type: ParameterizedTypeConstant,
            formals: Map<TypeParameterConstant, String>,
        ): String? {
            val (parameters, returns) = type.paramTypes.takeIf { it.size == 2 && it.all(TypeConstant::isTuple) } ?: return null
            if (type.underlyingType.definingConstant != type.constantPool.typeFunction().definingConstant) return null
            val results = returns.paramTypes.map { display(it, formals) }
            val result =
                when (results.size) {
                    0 -> "void"
                    1 -> results.single()
                    else -> results.joinToString(", ", "(", ")")
                }
            return "function $result(${parameters.paramTypes.joinToString(", ") { display(it, formals) }})"
        }

        /** [identity]'s name where every module imports it, as `Map`, and its path in its module otherwise, as `maps.HashMap`. */
        private fun className(identity: ClassConstant): String =
            if (identity.constantPool.getImplicitlyImportedIdentity(identity.name) == identity) identity.name else identity.pathString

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
