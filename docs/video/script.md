# RuleKeeper explainer: narration script

Written by `docs/video/make-video.swift`, which also builds the video. Each paragraph is one caption.

## 1. RuleKeeper

This is RuleKeeper.

It finds the money rules hidden in your code, and proves they still hold after every change. Let's see why that matters, with a real example.


## 2. A REAL EXAMPLE: Meet Maria

Meet Maria. She has 120 dollars in her account.

She pays a grocery bill of 125 dollars, so her balance goes to minus five dollars.

Her bank's policy is clear: an overdraft of five dollars or less is free. So Maria pays nothing.

Behind that promise is one line of code.


## 3. A REAL EXAMPLE: One character later

Now a developer, or an AI assistant, tidies up this code, and changes one character.

Next month, Maria is overdrawn by exactly five dollars again. This time, she is charged 25 dollars.

So is every customer overdrawn by exactly five dollars, against the bank's own policy.

And the bank's tests? All of them still pass. Nobody notices.


## 4. IT HAPPENS EVERYWHERE: Small changes, real money

This isn't one unlucky line. Money rules break in small ways all the time.

Rounding: a wire fee of six dollars sixteen and a half cents should round up to six seventeen. Change the rounding mode, and it rounds down.

Leap years: on February 29th, daily interest should divide by 366 days, not 365.

Fee caps: the terms promise a maximum wire fee of 50 dollars. Remove one line, and a large transfer is charged 75.

We planted these, and two more, in a demo bank. Its existing tests missed all five.


## 5. THE PROBLEM: Then the auditor asks

Then the auditor asks: which money rules must this code follow, who approved them, and do they still hold after last week's changes?

Today, the answer is usually spreadsheets, screenshots, and trust.


## 6. THE SOLUTION: RuleKeeper in five steps

RuleKeeper closes that gap in five steps.

It finds the money rules in Java code, and records how they actually behave.

People approve them.

They become checks that run on every change.

And every build produces signed evidence that an auditor can verify.

It runs inside your own network, and needs nothing but Java.


## 7. STEP 1: FIND: Find the money methods

Step one: find. RuleKeeper reads your Java code, and finds every method that handles money. In the demo bank, it found 11.

Pure calculations, like a fee or an interest formula, are safe to run, so RuleKeeper runs them.

Anything that saves to a database, calls another system, or reads the clock is never run. It's listed with the reason instead.


## 8. STEP 2: RECORD: Record how the code really behaves

Step two: record. RuleKeeper tries each calculation at the edges, where bugs hide.

For Maria's overdraft fee, it tries one cent below the limit, exactly at the limit, and one cent above.

Each answer is written down as the code's real behavior today. Across the demo bank, that's 334 examples.


## 9. STEP 3: APPROVE: People decide. AI only suggests.

Step three: approve. A person reads each rule in plain English, and answers: keep, bug, or don't know.

An AI model can suggest the wording, but it's only a suggestion, and it can never approve anything.

If Ana thinks a rule is a bug, it stays locked until a second person, Ben, confirms it.

No one can change a money rule alone.


## 10. STEP 4: CHECK: Rules become tests that run on every change

Step four: check. Each approved rule becomes an ordinary test that runs on every change.

Remember Maria's one-character change? Now the tests run on it.

Exactly five dollars should be free, but the code now charges 25. The build fails, before any customer is charged.

These checks caught all five planted bugs.

And to prove the checks themselves can fail, a mutation gate makes small deliberate changes to the code. The checks noticed 42 of 47.


## 11. STEP 5: PROVE: Signed evidence for auditors

Step five: prove. After every build, RuleKeeper writes an evidence file for the auditor.

It says who approved each rule and when, which tests ran, and which methods are not covered, and why.

The file is signed with the bank's own key.

Now suppose someone quietly edits a rule after signing.

The auditor runs one command, and the signature no longer matches. Verification fails, and names the file.


## 12. PRINCIPLES: Built to be trusted

Four principles run through all of it. AI never decides a verdict.

Code that isn't a pure calculation is never run.

Coverage is honest: everything not checked is listed.

And it's self-hosted. Your code stays in your network.


## 13. HOW TO USE IT: From your code to signed evidence

Here's how to use it. First, build it with Maven.

Run the rules command on your code. It finds the money methods, records their behavior, and drafts one rule file per method.

Optionally, ask an AI model to suggest the rule sentences.

Open the review screen, and decide each rule.

Generate the checks, and commit them with your code.

Finally, write the signed evidence, and give your auditor the public key and the verify command.


## 14. ON EVERY CHANGE: One GitHub Actions workflow

On GitHub, one workflow does all of this on every pull request.

It builds and tests, refuses invalid rules or stale checks, runs the mutation gate on the methods that changed, and attaches signed evidence to the run.

A run takes about a minute and a half. Merge only when it's green.


## 15. RuleKeeper

In short: the money rules your customers depend on are found, written down, approved by people, checked on every change, and proven with signed evidence.

So the next time a small change would have cost Maria 25 dollars, it never reaches her.

RuleKeeper. Keep the money rules honest.

---

Length: 6 min 0 s. Voice: macOS Ava (Enhanced).
