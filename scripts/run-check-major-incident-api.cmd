@echo off
rem Runs the live check of declaring a major incident in ServiceNow (writes one throwaway incident; see the header of check-major-incident-api.mjs).
node "%~dp0check-major-incident-api.mjs" %*
