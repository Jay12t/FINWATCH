package com.finwatch.identity.application;

import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Stream;

/** Refuses the passwords that people guess first, also when dressed up like P@ssw0rd123. */
final class CommonPasswords {
    /** Digits alone are phone numbers, dates and counting. Longer ones are left to the person. */
    private static final int DIGITS_ALONE = 12;
    private static final int FEWEST_DIFFERENT = 4;

    private static final List<String> RUNS = List.of(
            "abcdefghijklmnopqrstuvwxyz", "qwertyuiopasdfghjklzxcvbnm", "azertyuiopqsdfghjklmwxcvbn",
            "1234567890", "1q2w3e4r5t6y7u8i9o0p", "1qaz2wsx3edc4rfv5tgb6yhn7ujm", "qazwsxedcrfvtgbyhnujm");

    private static final Set<String> WORDS = Set.of((
            "password passwords passcode passphrase mypassword thepassword newpassword nopassword "
            + "pass word login signin welcome letmein openup opensesame secret topsecret changeme default "
            + "admin administrator root user username guest test tester testing demo sample example "
            + "finwatch finance money bank banking savings account wallet momo mobilemoney ecobank mtn "
            + "qwerty azerty asdf asdfgh zxcvbn qwertyuiop asdfghjkl qweasd qweasdzxc qwe abc abcd abcdef xyz "
            + "iloveyou loveyou ilovegod iloveme iloveu loveme lovely love lover mylove babygirl baby "
            + "princess prince queen king angel sunshine sunflower flower butterfly rainbow chocolate "
            + "jesus jesuschrist jesusislord god godisgood godislove godfirst thankyoujesus blessed blessing "
            + "blessings heaven faith grace hallelujah amen christ "
            + "football soccer basketball baseball chelsea arsenal liverpool barcelona realmadrid manchester "
            + "manchesterunited manunited juventus ronaldo messi neymar "
            + "superman batman spiderman ironman pokemon naruto dragon monkey tiger lion shadow master "
            + "starwars minecraft fortnite computer internet samsung iphone apple google facebook whatsapp "
            + "instagram youtube windows android nokia "
            + "ghana accra kumasi blackstars africa nigeria lagos knust legon "
            + "michael jordan jennifer jessica ashley daniel michelle charlie thomas robert joshua matthew "
            + "summer winter spring autumn monday friday sunday january december "
            + "freedom whatever trustno trustnoone hello helloworld hellohello goodluck family friends forever "
            + "mother father mummy daddy mom dad mama").split(" "));

    private CommonPasswords() {
    }

    /** @param personal the person's own name and email address, where they are known */
    static boolean isTooEasy(String password, String... personal) {
        String plain = password.toLowerCase(Locale.ROOT).replaceAll("\\s", "");
        if (plain.chars().distinct().count() < FEWEST_DIFFERENT
                || plain.length() < DIGITS_ALONE && plain.chars().allMatch(Character::isDigit)
                || isRun(plain)) {
            return true;
        }
        Set<String> easy = new HashSet<>(WORDS);
        Arrays.stream(personal).flatMap(CommonPasswords::partsOf).forEach(easy::add);
        String withoutEnds = plain.replaceAll("^[^\\p{L}]+|[^\\p{L}]+$", "");
        return Stream.of(plain, plain.replaceAll("[^\\p{L}]+$", ""), withoutEnds)
                .flatMap(form -> Stream.of(form, unmasked(form)))
                .map(form -> form.replaceAll("[^\\p{L}]", ""))
                .anyMatch(form -> easy.contains(form) || easy.contains(half(form)));
    }

    private static boolean isRun(String text) {
        String backwards = new StringBuilder(text).reverse().toString();
        return RUNS.stream().map(run -> run + run)
                .anyMatch(run -> run.contains(text) || run.contains(backwards));
    }

    private static Stream<String> partsOf(String value) {
        String name = value.toLowerCase(Locale.ROOT).replaceAll("@.*", "");
        return Stream.concat(Stream.of(name.replaceAll("[^\\p{L}]", "")), Arrays.stream(name.split("[^\\p{L}]+")))
                .filter(part -> part.length() >= 3);
    }

    private static String unmasked(String text) {
        return text.replace('@', 'a').replace('4', 'a').replace('3', 'e').replace('1', 'i').replace('!', 'i')
                .replace('0', 'o').replace('$', 's').replace('5', 's').replace('7', 't');
    }

    /** "passpass" is only "pass" typed twice. */
    private static String half(String text) {
        String first = text.substring(0, text.length() / 2);
        return text.equals(first + first) ? first : text;
    }
}
