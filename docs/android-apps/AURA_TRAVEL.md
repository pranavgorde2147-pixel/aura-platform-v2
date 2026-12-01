# AURA Travel (`aura_travel`) — Android Studio Guide

## Purpose
Travel planner & itinerary manager that reads/updates the user's saved travel preferences (`favourite_destination`, `seat_preference`) and stores tickets/itineraries in the private Vault.

## Key Server Capabilities Used
- `GET /api/apps/aura_travel/dashboard` — Includes `preferences` (`personal_preferences`) + `records`
- `POST /api/brain/preferences` — Save/update travel preferences (`favourite_destination`, `seat_preference`)
- `POST /api/apps/records` (`app_id: "aura_travel"`) — Save trip itineraries with `due_date`
- `POST /api/vault/documents` (`category: "Travel"`) — Upload boarding passes, hotel bookings, visas
- `POST /api/brain/chat` (`source_app: "aura_travel"`) — Ask *"Plan a 5-day trip using my travel preferences"*
