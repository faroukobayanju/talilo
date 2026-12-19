# Talilo hackathon design

Talilo lets a trader who receives bank transfers check a payment and hear the day's incoming total in Yoruba. The demo is for Zura Hack's AI and agents track, with 34 hours available at scoping and design as the priority.

## Approach

The approved demo combines payment lookup and daily receipts. Payment lookup opens with a customer saying they sent money. The daily total follows naturally and uses the same voice interface and ledger. A daily-total-only demo was simpler but lost the moment of checking the sale. Simulated outbound transfers would add a separate recipient and confirmation flow.

## Experience

The trader grants microphone access, enrolls the wake word once, and activates listening. While another app is open, they say “Talilo,” hear a cue, and ask in Yoruba. A visible notification offers a stop control. With one matching payment, Talilo reads back the amount, account, and time. With multiple matches, it announces that it could not confirm a unique payment and shows the candidates in Talilo. With no matches, it says it found no matching payment in the demo accounts.

On request, Talilo computes and reads the incoming total across both accounts for the fixed demo day. Both flows show the same amounts that the assistant speaks. An unclear amount or failed capture prompts a retry. Demo accounts are visibly labeled. Live bank connections, outbound transfers, savings, and automatic startup after reboot are outside the hackathon scope.

## Acceptance

A fluent Yoruba speaker asks both questions in their own words while another app stays open, with no taps after setup, then correctly explains whether the payment arrived and how much came in today. The demo includes one successful lookup followed by the daily total. Validate spoken naira amounts early with a fluent speaker.
