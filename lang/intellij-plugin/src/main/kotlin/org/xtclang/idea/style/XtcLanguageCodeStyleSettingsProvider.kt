package org.xtclang.idea.style

import com.intellij.application.options.CodeStyleAbstractConfigurable
import com.intellij.application.options.CodeStyleAbstractPanel
import com.intellij.application.options.IndentOptionsEditor
import com.intellij.application.options.SmartIndentOptionsEditor
import com.intellij.application.options.TabbedLanguageCodeStylePanel
import com.intellij.lang.Language
import com.intellij.psi.codeStyle.CodeStyleConfigurable
import com.intellij.psi.codeStyle.CodeStyleSettings
import com.intellij.psi.codeStyle.CodeStyleSettingsCustomizable
import com.intellij.psi.codeStyle.CommonCodeStyleSettings
import com.intellij.psi.codeStyle.LanguageCodeStyleSettingsProvider
import org.xtclang.idea.XtcIntelliJLanguage

/**
 * Provides Code Style settings for Ecstasy under Settings > Editor > Code Style > Ecstasy, a page with
 * the standard "Tabs and Indents" and "Wrapping and Braces" tabs. The platform makes that page
 * only for a provider that overrides [createConfigurable]; without it, the settings exist but
 * cannot be edited.
 *
 * Configures the standard "Tabs and Indents" panel with Ecstasy's default values:
 * - 4-space indent (matching `lib_ecstasy/` conventions)
 * - 8-space continuation indent (for `extends`/`implements` lines)
 * - No tab characters
 * - 120-character right margin
 *
 * The compiler formatter uses the right margin for token-boundary expression/list wrapping, and,
 * with "Comments: Wrap at right margin", off by default, to refill doc and block comment paragraphs.
 * Literal splitting and `xtc-format.toml` configuration are not implemented.
 */
class XtcLanguageCodeStyleSettingsProvider : LanguageCodeStyleSettingsProvider() {
    override fun getLanguage(): Language = XtcIntelliJLanguage

    override fun customizeDefaults(
        commonSettings: CommonCodeStyleSettings,
        indentOptions: CommonCodeStyleSettings.IndentOptions,
    ) {
        indentOptions.INDENT_SIZE = 4
        indentOptions.CONTINUATION_INDENT_SIZE = 8
        indentOptions.TAB_SIZE = 4
        indentOptions.USE_TAB_CHARACTER = false
        commonSettings.RIGHT_MARGIN = 120
    }

    override fun customizeSettings(
        consumer: CodeStyleSettingsCustomizable,
        settingsType: SettingsType,
    ) {
        if (settingsType == SettingsType.INDENT_SETTINGS) {
            consumer.showStandardOptions(
                "INDENT_SIZE",
                "CONTINUATION_INDENT_SIZE",
                "TAB_SIZE",
                "USE_TAB_CHARACTER",
            )
        } else if (settingsType == SettingsType.WRAPPING_AND_BRACES_SETTINGS) {
            consumer.showStandardOptions("RIGHT_MARGIN", "WRAP_COMMENTS")
        }
    }

    override fun getCodeSample(settingsType: SettingsType): String = CODE_SAMPLE

    // with this provider, the editor shows only the options customizeSettings names: the formatter has no smart tabs, and
    // keeps no indentation on empty lines
    override fun getIndentOptionsEditor(): IndentOptionsEditor = SmartIndentOptionsEditor(this)

    override fun createConfigurable(
        baseSettings: CodeStyleSettings,
        modelSettings: CodeStyleSettings,
    ): CodeStyleConfigurable =
        object : CodeStyleAbstractConfigurable(baseSettings, modelSettings, configurableDisplayName) {
            override fun createPanel(settings: CodeStyleSettings): CodeStyleAbstractPanel =
                object : TabbedLanguageCodeStylePanel(XtcIntelliJLanguage, currentSettings, settings) {
                    override fun initTabs(settings: CodeStyleSettings) {
                        addIndentOptionsTab(settings)
                        addWrappingAndBracesTab(settings)
                    }
                }
        }

    companion object {
        private val CODE_SAMPLE =
            """
            module myapp {
                /**
                 * A person with a name and age.
                 */
                const Person(String name, Int age)
                        implements Stringable {
                    @Override
                    Int estimateStringLength() {
                        return name.size + 10;
                    }

                    @Override
                    Appender<Char> appendTo(Appender<Char> buf) {
                        return buf.addAll(${'$'}"{name} (age={age})");
                    }
                }

                void run() {
                    Person[] people = [
                        new Person("Alice", 30),
                        new Person("Bob", 25),
                    ];

                    for (Person person : people) {
                        @Inject Console console;
                        console.print(person);
                    }

                    switch (people.size) {
                    case 0:
                        console.print("No people");
                        break;
                    case 1:
                        console.print("One person");
                        break;
                    default:
                        console.print(${'$'}"Found {people.size} people");
                        break;
                    }
                }
            }
            """.trimIndent()
    }
}
