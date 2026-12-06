@echo off
chcp 65001 >nul
cd /d %~dp0
title 전장 기록 PC 에이전트
python hs_bg_agent.py
pause

