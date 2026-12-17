# Dørvagt / Call Bouncer 1.13 · Google Play review

Package dk.rhea.callerid · version code 14

## Reviewer instructions

Open Call Bouncer (Dørvagt) and tap **Demo • Simulate a call** on the home screen.
No sign-in, phone role or contacts permission is needed for these four examples.
Allow notifications if you want to see the alert as well as the on-screen result.

1. Tap **Spam**. The result shows rejection by default, or silence if rejection was disabled in settings.
2. Tap **Suspicious**. The result shows that the call would ring with a warning.
3. Tap **Safe**, then **Unknown**. Both show normal ringing.

These examples use local fixtures. They do not place a call, test the network service or add entries to screened history.

## Live verification on a phone

Use Android 10 or later with mobile service and internet. Choose **Set as spam app** and confirm the Android call screening role. Call the device from an unsaved visible number. Android delivers the incoming number to CallScreeningService. The app sends it to the lookup service for classification. When the call ends, open **View screened calls** to check the number and latest verdict. Use **Clear history** to delete local entries. This does not erase server records.

The app keeps up to 100 incoming screening events locally, grouped by number for display. It does not read the system call log or SMS messages. Contacts are optional for local name display.

## Submission checklist

- Check the signed bundle and version code against Play Console. Replace older artifacts requesting restricted permissions where applicable, including test tracks.
- Check the permissions declaration against the uploaded bundle. Remove the obsolete SMS/Call Log use case if no active artifact needs it.
- Reconcile the listing, privacy policy and Data safety answers with local storage and server-side number processing. Include the instructions above in review notes.
- Record a live phone test with test numbers only. Label the separate simulation clearly. Check footage for personal information before sharing.
