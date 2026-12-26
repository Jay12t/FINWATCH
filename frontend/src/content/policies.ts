/**
 * Every statement here describes what FINWATCH really does. When the app changes what it stores,
 * shares or deletes, change this text and the version numbers in application.yml with it.
 */
export type PolicyKind = "terms" | "privacy";

export interface PolicySection {
  title: string;
  /** A string is a paragraph; an array is a list. */
  body: (string | string[])[];
}

export const policyUpdated = "26 December 2026";

export const policies: Record<PolicyKind, { title: string; summary: string[]; sections: PolicySection[] }> = {
  terms: {
    title: "Terms of Service",
    summary: [
      "FINWATCH helps you record and understand your money. It does not hold it or move it.",
      "You type in your own records, so the totals are only as right as what you enter.",
      "Nothing here is financial advice.",
      "You can delete your account at any time in Settings.",
    ],
    sections: [
      {
        title: "About these terms",
        body: [
          "These terms are the rules for using FINWATCH. By creating an account you agree to them. If you do not agree, please do not use FINWATCH.",
          "The Privacy Policy explains what we do with your information. Please read both.",
        ],
      },
      {
        title: "What FINWATCH does",
        body: [
          "FINWATCH is a personal record of your money. You can use it to:",
          [
            "list your accounts, such as bank, mobile money, savings and loans",
            "record income, expenses and transfers",
            "set savings goals",
            "see reports and insights made from your own records",
          ],
        ],
      },
      {
        title: "What FINWATCH does not do",
        body: [
          [
            "It is not a bank, a mobile money service, a lender or an investment company.",
            "It does not hold your money, make payments or connect to your bank.",
            "A transfer you record in FINWATCH does not move real money. You must still make it with your bank or mobile money provider.",
            "A savings goal is a plan and a record. FINWATCH does not keep the savings for you.",
          ],
        ],
      },
      {
        title: "Who can use FINWATCH",
        body: [
          "You must be at least 18 years old. You must give your real date of birth and an email address that belongs to you.",
          "Your account is for you only. Please do not create one for someone else without their permission.",
        ],
      },
      {
        title: "Keeping your account safe",
        body: [
          [
            "Choose a password of at least 8 characters that you do not use anywhere else, and keep it private. A few words together work well.",
            "Do not share the codes we email to you.",
            "Sign out when you use a phone or computer that other people use.",
            "If you think someone else has got in, reset your password straight away.",
          ],
          "FINWATCH will never ask for your bank password, card PIN or mobile money PIN. Do not type them anywhere in the app, including in descriptions and references.",
        ],
      },
      {
        title: "Safety measures in place",
        body: [
          "This is what FINWATCH does today to protect your account:",
          [
            "Passwords are scrambled before they are saved, so we cannot read them. Common passwords are refused and, when you join, so are ones made from your own name or email.",
            "You confirm your email with a six-digit code. It works for one minute and allows three tries.",
            "After five wrong passwords from the same place, signing in from there is paused for up to 15 minutes.",
            "You can add a passkey and sign in with your face, fingerprint or device PIN. These never leave your device.",
            "Settings shows recent sign-ins and wrong passwords, so you can spot anything unusual.",
            "Changing or resetting your password signs out your other devices.",
            "A password reset link works once and ends after 30 minutes. You can add a security question to protect it further.",
            "The online site uses a secure connection (https), and its database cannot be reached from the internet.",
            "The online site saves a backup copy every day.",
            "While FINWATCH is being tested, you need an invitation code to join the online site.",
          ],
          "These measures lower the risk but cannot remove it. We may improve or change them as FINWATCH grows.",
        ],
      },
      {
        title: "Your records",
        body: [
          "The information you enter stays yours. You let us store it and work with it only so that FINWATCH can run for you.",
          "You are responsible for entering it correctly. Saved transactions and transfers cannot be edited, so that your history stays reliable. To correct a mistake, reverse the transaction or record a transfer back, then enter it again.",
          "Check important figures against your bank or mobile money statement. If the two differ, trust the statement.",
        ],
      },
      {
        title: "Not financial advice",
        body: [
          "Reports, insights and savings figures are worked out from what you entered. They are for information only. They are not financial, investment, tax or legal advice.",
          "Please speak to a qualified person before you make an important money decision.",
        ],
      },
      {
        title: "Fair use",
        body: [
          "When you use FINWATCH, you must not:",
          [
            "break the law or use it to hide or support fraud",
            "try to see or change another person's account or records",
            "try to break, overload or get around the security of the service",
            "use automated tools to create accounts or collect information",
            "pretend to be someone else, or pretend to be FINWATCH",
          ],
        ],
      },
      {
        title: "Cost",
        body: [
          "FINWATCH is free to use today. If we ever add something you pay for, we will show you the price first, and you will be able to choose. Your internet provider may charge you for data.",
        ],
      },
      {
        title: "Changes and interruptions",
        body: [
          "FINWATCH is still being built. Features may be added, changed or removed, and the service may sometimes be slow or unavailable.",
          "We work to keep your records safe, but no service can promise it will never lose data. Download your reports from time to time so that you have your own copy.",
        ],
      },
      {
        title: "Ending your use",
        body: [
          "You can stop at any time. To delete your account, open Settings, choose to delete it and confirm with your password. This erases your profile and records and cannot be undone.",
          "We may limit or close an account that breaks these terms or puts other people at risk. Where we can, we will tell you why.",
        ],
      },
      {
        title: "Our responsibility to you",
        body: [
          "FINWATCH is provided as it is. As far as the law allows, we are not responsible for losses that come from wrong or missing entries, from decisions made using the app, or from times when it is unavailable.",
          "Nothing in these terms takes away rights that the law gives you and that cannot be given up.",
        ],
      },
      {
        title: "Changes to these terms",
        body: [
          "We may update these terms. The date at the top shows the latest version. If a change is important, we will tell you before it applies to you.",
        ],
      },
      {
        title: "Still to be added",
        body: [
          "Before FINWATCH opens to the public, this page will also say who legally runs FINWATCH, how to contact us and which country's law applies.",
        ],
      },
    ],
  },
  privacy: {
    title: "Privacy Policy",
    summary: [
      "We store what you type in, so that the app can work for you.",
      "We do not sell your information or show adverts.",
      "We never ask for bank passwords, PINs or full account numbers.",
      "Deleting your account erases your records.",
    ],
    sections: [
      {
        title: "What we store",
        body: [
          "About you:",
          [
            "your name, email address, date of birth and country",
            "your password and the answer to your security question, both scrambled so that we cannot read them",
            "if you add a passkey, its name and public key; your face, fingerprint and device PIN never leave your device",
            "when you accepted these policies, and which version",
            "when your account is opened or a wrong password is tried, when your password or passkeys change, and the kind of device used, such as Chrome on Windows",
          ],
          "About your money, only what you enter:",
          [
            "account names, types, currencies, balances and provider names, and the last 4 digits of an account number if you add them",
            "transactions and transfers, with their dates, amounts, descriptions and references",
            "categories and savings goals",
          ],
          "We also keep a history of changes to your records, so that balances can be checked.",
        ],
      },
      {
        title: "What we do not collect",
        body: [
          [
            "bank, card or mobile money passwords, PINs or one-time codes",
            "full account or card numbers",
            "your contacts, photos or location",
          ],
          "Please do not type any of these into descriptions or references.",
        ],
      },
      {
        title: "How we use it",
        body: [
          [
            "to sign you in and keep your account safe",
            "to show your balances, reports, insights and goals",
            "to check that you are at least 18",
            "to email you verification codes and password reset links",
          ],
          "We do not use your records for advertising, and we do not sell them.",
        ],
      },
      {
        title: "Totals shown to the public",
        body: [
          "Our home page shows a few combined counts, such as how many people use FINWATCH and how many records have been made. Your activity is part of those counts. They never show names, amounts or anything about one person.",
        ],
      },
      {
        title: "Who else is involved",
        body: [
          "We use a small number of outside services:",
          [
            "Microsoft Azure runs the server for the online site. Your records are stored on it, in South Africa.",
            "Google Gmail sends our emails, so it handles your email address and the message.",
            "Google Fonts supplies the lettering. Your browser fetches it from Google, which can see your internet address when it does.",
          ],
          "People who run FINWATCH can reach the database when they need to maintain it. We may also have to share information if the law requires it.",
        ],
      },
      {
        title: "Cookies and your device",
        body: [
          "We use only what the app needs to work:",
          [
            "a cookie that keeps you signed in",
            "a cookie that protects your forms from being sent by other websites",
            "a note on your device of your light or dark choice and which balances you hid",
          ],
          "We do not use advertising or tracking cookies.",
        ],
      },
      {
        title: "How we protect it",
        body: [
          "Passwords and security answers are scrambled, each person's records are kept apart, and pages with your records need you to sign in. The online site uses a secure connection (https).",
          "The Terms of Service list the other safety measures. No system is perfectly safe, so a strong password of your own matters too.",
        ],
      },
      {
        title: "How long we keep it",
        body: [
          "We keep your information while you have an account. When you delete the account, your profile, accounts, transactions, categories and goals are erased from the live system. Daily backup copies of the online site may keep them for about a week longer.",
          "Sign-ins and wrong passwords are kept for 90 days, and older ones are erased the next time you sign in. Changes to your password and passkeys are kept until you delete your account.",
          "An account you remove from your list is hidden, not erased. Its records stay until you delete your FINWATCH account.",
          "If you answer the question about why you are leaving, we keep the answer without your name or anything linking it to you.",
        ],
      },
      {
        title: "Your choices",
        body: [
          [
            "See your information in the app at any time.",
            "Change your country in Settings.",
            "Download your reports as a file from the Reports page.",
            "Delete your account in Settings.",
          ],
          "The law where you live may give you more rights over your information.",
        ],
      },
      {
        title: "Age",
        body: ["FINWATCH is for people aged 18 and over. We do not knowingly keep accounts for anyone younger."],
      },
      {
        title: "Changes to this policy",
        body: [
          "If we change how we use your information, we will update this page and its date. If a change is important, we will tell you before it applies to you.",
        ],
      },
      {
        title: "Still to be added",
        body: [
          "Before FINWATCH opens to the public, this page will also say who is legally responsible for your information, how to contact them and how to make a complaint.",
        ],
      },
    ],
  },
};
